package com.on.ebx.refdata.core;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import javax.management.MBeanServer;
import javax.management.ObjectName;

import com.orchestranetworks.service.Session;

/**
 * The connector accelerator's in-JVM bridge: the platform MBean {@code com.on.ebx.connectors:type=InJvmMcp} that
 * ebx-connectors registers at repository startup. It answers the JSON-RPC messages of {@code /ebx-connectors/rest/mcp}
 * with the {@link Session} object the caller hands over, so a refresh runs with the caller's own rights, needs no
 * password and no HTTP, and works the same under SSO. Only code already running in this JVM and already holding an
 * EBX session can use it (a Session is not serializable, so a remote JMX client cannot call it).
 * <p>
 * An MBean call has no timeout of its own: each call runs on a small daemon pool and is given up after
 * {@code -Debx.refdata.bridgeTimeoutSeconds} (default 600).
 */
public final class ConnectorsBridge
{
	public static final String OBJECT_NAME = "com.on.ebx.connectors:type=InJvmMcp";
	private static final String[] SIGNATURE = { "java.lang.Object", "java.lang.String" };
	static final int MAX_THREADS = 4;
	private static final AtomicInteger IDS = new AtomicInteger();
	private static volatile ExecutorService pool;

	private ConnectorsBridge()
	{
	}

	/** True when ebx-connectors is started in this JVM with its bridge. */
	public static boolean available()
	{
		try
		{
			return ManagementFactory.getPlatformMBeanServer().isRegistered(new ObjectName(ConnectorsBridge.OBJECT_NAME));
		}
		catch (final Exception ex)
		{
			return false;
		}
	}

	/** connectors_sync of one inbound feed; the tool's result (count, created, updated, errors…) as a map. */
	public static Map<String, Object> sync(final Session pSession, final String pMapping, final String pInputs, final int pMax, final boolean pDryRun)
		throws IOException
	{
		final Map<String, Object> args = new LinkedHashMap<String, Object>();
		args.put("mapping", pMapping);
		args.put("max", Integer.valueOf(pMax));
		args.put("dryRun", Boolean.valueOf(pDryRun));
		if (pInputs != null)
		{
			args.put("inputs", pInputs);
		}
		return ConnectorsBridge.call(pSession, "connectors_sync", args);
	}

	public static Map<String, Object> call(final Session pSession, final String pTool, final Map<String, Object> pArgs) throws IOException
	{
		final Map<String, Object> params = new LinkedHashMap<String, Object>();
		params.put("name", pTool);
		params.put("arguments", pArgs);
		final Map<String, Object> message = new LinkedHashMap<String, Object>();
		message.put("jsonrpc", "2.0");
		message.put("id", Integer.valueOf(ConnectorsBridge.IDS.incrementAndGet()));
		message.put("method", "tools/call");
		message.put("params", params);
		final String answer = ConnectorsBridge.exchange(pSession, JsonOut.write(message));
		return ConnectorsBridge.toolResult(answer);
	}

	/** The tool's JSON result from a JSON-RPC answer; IOException with the tool's or the protocol's message on failure. Pure. */
	static Map<String, Object> toolResult(final String pAnswer) throws IOException
	{
		final Map<String, Object> answer;
		try
		{
			answer = MiniJson.object(MiniJson.parse(pAnswer));
		}
		catch (final RuntimeException ex)
		{
			throw new IOException("connector bridge: unreadable answer");
		}
		if (answer.get("error") != null)
		{
			throw new IOException("connector bridge: " + MiniJson.text(MiniJson.object(answer.get("error")), "message"));
		}
		final Map<String, Object> result = MiniJson.object(answer.get("result"));
		final List<Object> content = MiniJson.array(result.get("content"));
		final String text = content.isEmpty() ? null : MiniJson.text(MiniJson.object(content.get(0)), "text");
		if (Boolean.TRUE.equals(result.get("isError")))
		{
			String m = text == null ? "failed" : text;
			try
			{
				final String inner = RefreshJobs.errorText(text);
				if (!inner.isEmpty())
				{
					m = inner.substring(2);
				}
			}
			catch (final RuntimeException ex)
			{
				// plain text
			}
			throw new IOException(m.length() > 200 ? m.substring(0, 200) + "…" : m);
		}
		if (text == null)
		{
			return new LinkedHashMap<String, Object>();
		}
		try
		{
			return MiniJson.object(MiniJson.parse(text));
		}
		catch (final RuntimeException ex)
		{
			throw new IOException("connector bridge: the tool did not answer JSON");
		}
	}

	private static String exchange(final Session pSession, final String pMessage) throws IOException
	{
		final Future<String> future;
		try
		{
			// a steward-approved load (Governance.asModule) stays approved on the worker thread that writes it
			final boolean moduleWork = com.on.ebx.refdata.governance.Governance.isModuleWork();
			future = ConnectorsBridge.pool().submit(() -> {
			final MBeanServer server = ManagementFactory.getPlatformMBeanServer();
			final Object[] answer = new Object[1];
			final Exception[] failure = new Exception[1];
			final Runnable call = () -> {
				try
				{
					answer[0] = server.invoke(new ObjectName(ConnectorsBridge.OBJECT_NAME), "handle", new Object[] { pSession, pMessage },
						ConnectorsBridge.SIGNATURE);
				}
				catch (final Exception ex)
				{
					failure[0] = ex;
				}
			};
			if (moduleWork)
			{
				com.on.ebx.refdata.governance.Governance.asModule(call);
			}
			else
			{
				call.run();
			}
			if (failure[0] != null)
			{
				throw failure[0];
			}
			return answer[0] == null ? "" : answer[0].toString();
			});
		}
		catch (final java.util.concurrent.RejectedExecutionException ex)
		{
			throw new IOException("connector bridge busy: " + ConnectorsBridge.MAX_THREADS + " calls still running");
		}
		try
		{
			return future.get(ConnectorsBridge.timeoutSeconds(), TimeUnit.SECONDS);
		}
		catch (final TimeoutException ex)
		{
			future.cancel(true);
			throw new IOException("connector bridge: no answer within " + ConnectorsBridge.timeoutSeconds() + " s");
		}
		catch (final InterruptedException ex)
		{
			future.cancel(true);
			Thread.currentThread().interrupt();
			throw new IOException("interrupted");
		}
		catch (final ExecutionException ex)
		{
			final Throwable cause = ex.getCause() == null ? ex : ex.getCause();
			throw new IOException("connector bridge: " + cause.getClass().getSimpleName());
		}
	}

	static long timeoutSeconds()
	{
		try
		{
			return Math.max(10L, Long.parseLong(System.getProperty("ebx.refdata.bridgeTimeoutSeconds", "600").trim()));
		}
		catch (final NumberFormatException ex)
		{
			return 600L;
		}
	}

	private static synchronized ExecutorService pool()
	{
		if (ConnectorsBridge.pool == null)
		{
			final AtomicInteger n = new AtomicInteger();
			final ThreadPoolExecutor created = new ThreadPoolExecutor(0, ConnectorsBridge.MAX_THREADS, 60L, TimeUnit.SECONDS,
				new SynchronousQueue<Runnable>(), r -> {
					final Thread t = new Thread(r, "refdata-bridge-" + n.incrementAndGet());
					t.setDaemon(true);
					return t;
				});
			ConnectorsBridge.pool = created;
		}
		return ConnectorsBridge.pool;
	}

	/** Stops the pool (module shutdown). */
	static synchronized void shutdown()
	{
		if (ConnectorsBridge.pool != null)
		{
			ConnectorsBridge.pool.shutdownNow();
			ConnectorsBridge.pool = null;
		}
	}
}
