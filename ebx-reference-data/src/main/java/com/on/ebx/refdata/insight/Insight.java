package com.on.ebx.refdata.insight;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Session;

/**
 * The bridge to the Insight add-on ({@code ebx-addon-dpra}), optional: when the add-on is absent nothing here touches
 * its classes, so the module loads without it. With it, the module registers the function "[RefHub] Calls" (usage
 * statistics grouped by consumer, application, channel, operation or reference data), which the indicators and the
 * dashboard that Setup installs use.
 */
public final class Insight
{
	static final String API = "com.orchestranetworks.addon.dpra.function.FunctionDefinition";
	private static volatile boolean registered;
	private static volatile String state = "not checked";

	private Insight()
	{
	}

	/** Whether the Insight add-on's API is on the server. */
	public static boolean present()
	{
		try
		{
			Class.forName(Insight.API, false, Insight.class.getClassLoader());
			return true;
		}
		catch (final ClassNotFoundException | LinkageError ex)
		{
			return false;
		}
	}

	public static boolean registered()
	{
		return Insight.registered;
	}

	/**
	 * Registers the usage function once the add-on is ready (it saves the function in its configuration only after its
	 * own start): tries every 15 s for up to 10 minutes.
	 */
	public static void registerLater(final LoggingCategory pLog)
	{
		if (!Insight.present())
		{
			Insight.state = "Insight add-on (ebx-addon-dpra) not installed";
			pLog.info("[refdata] " + Insight.state + ": usage statistics stay on the hub page and the REST API");
			return;
		}
		final Thread thread = new Thread(() -> {
			for (int attempt = 0; attempt < 40 && !Insight.registered; attempt++)
			{
				try
				{
					Thread.sleep(15000L);
					if (UsageFunction.ready())
					{
						UsageFunction.register();
						Insight.registered = true;
						Insight.state = "function " + UsageFunction.CODE + " registered";
						pLog.info("[refdata] Insight: " + Insight.state);
					}
				}
				catch (final InterruptedException ex)
				{
					Thread.currentThread().interrupt();
					return;
				}
				catch (final Throwable ex)
				{
					Insight.state = "registration failed: " + ex;
				}
			}
			if (!Insight.registered)
			{
				pLog.warn("[refdata] Insight: " + Insight.state);
			}
		}, "ebx-reference-data-insight");
		thread.setDaemon(true);
		thread.start();
	}

	/** For /v1/status and Setup. */
	public static Map<String, Object> status()
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("addon", Boolean.valueOf(Insight.present()));
		out.put("functionRegistered", Boolean.valueOf(Insight.registered));
		out.put("function", UsageFunctionNames.CODE);
		out.put("state", Insight.state);
		return out;
	}

	/** Runs the given indicators now with the caller's session (after Setup installs them): id → result or error. */
	public static Map<String, Object> run(final Session pSession, final List<String> pIndicatorIds)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		if (!Insight.present())
		{
			out.put("error", "The Insight add-on is not installed");
			return out;
		}
		final List<Object> results = new ArrayList<Object>();
		for (final String id : pIndicatorIds)
		{
			results.add(UsageFunction.execute(pSession, id));
		}
		out.put("executions", results);
		return out;
	}
}
