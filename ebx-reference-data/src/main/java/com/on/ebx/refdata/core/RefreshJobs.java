package com.on.ebx.refdata.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;

/**
 * Server-side refresh of a data source, run as a background job so that long sources (ICD-10-CM: about 330 pages)
 * do not hold an HTTP request open. A job calls the connector accelerator's synchronisation API
 * ({@code /ebx-connectors/rest/v1/sync/<feed>}) with the caller's own credentials, so it can do nothing the caller
 * could not do; the credentials live in memory for the duration of the job only.
 *
 * <ul>
 * <li>Simple sources: one call.</li>
 * <li>Paged sources (ICD-10-CM, UCUM from the US National Library of Medicine, which pages by offset and caps a search
 * at 7,500 rows): the job plans code prefixes with the NLM API, then calls the feed once per prefix and page of 500.</li>
 * <li>One-call-per-key sources (PubChem substances, FDA NDC products): one call per key, the keys being those of the
 * table plus the module's seed list.</li>
 * </ul>
 * A dry run reads the source and writes nothing; for paged and per-key sources it runs the first page or the first
 * five keys and reports the plan size.
 *
 * <p>Limits: two jobs at a time ({@code -Debx.refdata.jobs.threads}), one job per source, 50 finished jobs kept for 24 h.
 */
public final class RefreshJobs
{
	public static final String PROP_THREADS = "ebx.refdata.jobs.threads";
	public static final String PROP_CONNECTORS_BASE = "ebx.refdata.connectorsBaseUrl";
	public static final String PROP_NLM_BASE = "ebx.refdata.nlmBaseUrl";

	static final Map<String, String> PAGED = new LinkedHashMap<String, String>();
	static final Map<String, String> PER_KEY = new LinkedHashMap<String, String>();

	static
	{
		RefreshJobs.PAGED.put("ICD10CM", "icd10cm");
		RefreshJobs.PAGED.put("UCUM", "ucum");
		RefreshJobs.PER_KEY.put("SUBSTANCES", "Substance/name");
		RefreshJobs.PER_KEY.put("NDC_PRODUCTS", "Product/productNdc");
	}

	private static final int KEEP = 50;
	private static final long KEEP_MS = 24 * 3600 * 1000L;
	private static final int PAGE = 500;
	private static final int NLM_CAP = 7500;

	/** Credentials of the caller, forwarded to the connector accelerator; never logged, never returned. */
	public static final class Credentials
	{
		final String authorization;
		final String cookie;
		/** The caller's EBX session, for the in-JVM bridge of the connector accelerator (preferred: no secret travels). */
		final com.orchestranetworks.service.Session session;

		public Credentials(final String pAuthorization, final String pCookie, final com.orchestranetworks.service.Session pSession)
		{
			this.authorization = pAuthorization;
			this.cookie = pCookie;
			this.session = pSession;
		}

		/** "bearer", "basic", "session" or "none": what kind of credential the job carries (never the value). */
		String kind()
		{
			if (this.session != null && ConnectorsBridge.available())
			{
				return "session";
			}
			if (this.authorization != null && !this.authorization.isEmpty())
			{
				final String a = this.authorization.trim().toLowerCase(java.util.Locale.ROOT);
				return a.startsWith("bearer ") ? "bearer" : a.startsWith("basic ") ? "basic" : "other";
			}
			return this.cookie != null && !this.cookie.isEmpty() ? "cookie" : "none";
		}

		boolean isEmpty()
		{
			return this.session == null && (this.authorization == null || this.authorization.isEmpty()) && (this.cookie == null || this.cookie.isEmpty());
		}
	}

	/** A refresh job. */
	public static final class Job
	{
		final String id = UUID.randomUUID().toString();
		final String source;
		final String user;
		final boolean dryRun;
		final long startedAt = System.currentTimeMillis();
		volatile long finishedAt;
		volatile String status = "QUEUED";
		volatile String progress = "";
		volatile String sample;
		final Map<String, Long> counts = new ConcurrentHashMap<String, Long>();
		final List<String> errors = Collections.synchronizedList(new ArrayList<String>());
		volatile Credentials credentials;
		final String authKind;

		Job(final String pSource, final String pUser, final boolean pDryRun, final Credentials pCredentials)
		{
			this.source = pSource;
			this.user = pUser;
			this.dryRun = pDryRun;
			this.credentials = pCredentials;
			this.authKind = pCredentials == null ? "none" : pCredentials.kind();
		}

		public String id()
		{
			return this.id;
		}

		public String user()
		{
			return this.user;
		}

		public boolean finished()
		{
			return this.finishedAt > 0;
		}

		public Map<String, Object> json()
		{
			final Map<String, Object> out = new LinkedHashMap<String, Object>();
			out.put("jobId", this.id);
			out.put("source", this.source);
			out.put("dryRun", Boolean.valueOf(this.dryRun));
			out.put("auth", this.authKind);
			out.put("status", this.status);
			out.put("progress", this.progress);
			out.put("startedAt", new java.util.Date(this.startedAt));
			out.put("finishedAt", this.finishedAt > 0 ? new java.util.Date(this.finishedAt) : null);
			out.put("counts", new LinkedHashMap<String, Long>(this.counts));
			if (this.sample != null)
			{
				out.put("sample", this.sample);
			}
			synchronized (this.errors)
			{
				out.put("errors", new ArrayList<String>(this.errors));
			}
			return out;
		}
	}

	private static final Map<String, Job> JOBS = new ConcurrentHashMap<String, Job>();
	private static volatile ExecutorService executor;

	private RefreshJobs()
	{
	}

	private static synchronized ExecutorService executor()
	{
		if (RefreshJobs.executor == null || RefreshJobs.executor.isShutdown())
		{
			int threads = 2;
			try
			{
				threads = Math.max(1, Math.min(8, Integer.parseInt(System.getProperty(RefreshJobs.PROP_THREADS, "2").trim())));
			}
			catch (final NumberFormatException ex)
			{
				threads = 2;
			}
			RefreshJobs.executor = new ThreadPoolExecutor(threads, threads, 60, TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(20), pRunnable -> {
				final Thread thread = new Thread(pRunnable, "ebx-reference-data-refresh");
				thread.setDaemon(true);
				return thread;
			});
		}
		return RefreshJobs.executor;
	}

	/** Stops the workers (module shutdown); running jobs end at their next call. */
	public static synchronized void shutdown()
	{
		if (RefreshJobs.executor != null)
		{
			RefreshJobs.executor.shutdownNow();
			RefreshJobs.executor = null;
		}
		ConnectorsBridge.shutdown();
	}

	public static Job get(final String pId)
	{
		RefreshJobs.prune();
		return RefreshJobs.JOBS.get(pId);
	}

	public static List<Job> list()
	{
		RefreshJobs.prune();
		final List<Job> out = new ArrayList<Job>(RefreshJobs.JOBS.values());
		out.sort((a, b) -> Long.compare(b.startedAt, a.startedAt));
		return out;
	}

	private static void prune()
	{
		final long now = System.currentTimeMillis();
		final List<Job> finished = new ArrayList<Job>();
		for (final Job job : RefreshJobs.JOBS.values())
		{
			if (job.finished())
			{
				finished.add(job);
			}
		}
		finished.sort((a, b) -> Long.compare(b.finishedAt, a.finishedAt));
		for (int i = 0; i < finished.size(); i++)
		{
			final Job job = finished.get(i);
			if (i >= RefreshJobs.KEEP || now - job.finishedAt > RefreshJobs.KEEP_MS)
			{
				RefreshJobs.JOBS.remove(job.id);
			}
		}
	}

	/**
	 * Starts a refresh of a source. Checks first (synchronously): the source exists and is active, it has a feed, the
	 * user may write its target table (a dry run needs read access only), and no job runs for it.
	 */
	public static Job start(final HubData pHub, final String pSourceId, final boolean pDryRun, final Credentials pCredentials, final String pBaseUrl,
		final List<String> pSeedKeys)
	{
		if (!Checks.matches(Checks.SOURCE_ID, pSourceId))
		{
			throw new HubData.Refused(400, "Invalid source id");
		}
		if (pCredentials == null || pCredentials.isEmpty())
		{
			throw new HubData.Refused(401, "A refresh needs the caller's credentials (Authorization header or EBX session)");
		}
		final Adaptation source = pHub.record(pHub.table("ReferenceSource"), pSourceId);
		if (Boolean.FALSE.equals(source.get(Path.parse("./active"))))
		{
			throw new HubData.Refused(409, "Source " + pSourceId + " is not active");
		}
		final Object mapping = source.get(Path.parse("./mappingId"));
		if (mapping == null)
		{
			throw new HubData.Refused(409, "Source " + pSourceId + " has no feed: run Setup, step 1");
		}
		final String target = String.valueOf(source.get(Path.parse("./targetTable")));
		final String targetName = target.startsWith("/root/") ? target.substring(6) : target;
		final AdaptationTable table = pHub.table(targetName);
		final SchemaNode tableNode = table.getTableNode();
		if (!pDryRun && !pHub.session().getPermissions().getNodeAccessPermission(tableNode, pHub.dataset()).isReadWrite())
		{
			throw new HubData.Refused(403, "You may not change table " + targetName);
		}
		for (final Job job : RefreshJobs.JOBS.values())
		{
			if (!job.finished() && job.source.equals(pSourceId))
			{
				throw new HubData.Refused(409, "A refresh of " + pSourceId + " is already running (job " + job.id + ")");
			}
		}
		final List<String> keys = new ArrayList<String>();
		final String perKey = RefreshJobs.PER_KEY.get(pSourceId);
		if (perKey != null)
		{
			final String[] tf = perKey.split("/");
			final Set<String> set = new LinkedHashSet<String>();
			for (final Adaptation row : pHub.all(pHub.table(tf[0]), null, 100000))
			{
				final Object k = row.get(Path.parse("./" + tf[1]));
				if (k != null)
				{
					set.add(String.valueOf(k));
				}
			}
			if (pSeedKeys != null)
			{
				set.addAll(pSeedKeys);
			}
			keys.addAll(set);
			Collections.sort(keys);
		}
		final Job job = new Job(pSourceId, pHub.session().getUserReference().getUserId(), pDryRun, pCredentials);
		final String feed = String.valueOf(mapping);
		final String base = RefreshJobs.base(pBaseUrl);
		RefreshJobs.JOBS.put(job.id, job);
		try
		{
			final Runnable after = pDryRun || !pSourceId.startsWith(com.on.ebx.refdata.crosswalk.Subscriptions.SOURCE_PREFIX) ? null
				: com.on.ebx.refdata.crosswalk.Subscriptions.reindexAfter(pHub, pSourceId);
			RefreshJobs.executor().execute(() -> {
				RefreshJobs.run(job, feed, base, keys);
				if (after != null && !"FAILED".equals(job.status))
				{
					try
					{
						after.run();
						job.progress = "Done, values indexed in the crosswalk";
					}
					catch (final RuntimeException ex)
					{
						job.errors.add("Indexing in the crosswalk: " + RefreshJobs.safe(ex.getMessage()));
					}
				}
			});
		}
		catch (final java.util.concurrent.RejectedExecutionException ex)
		{
			RefreshJobs.JOBS.remove(job.id);
			throw new HubData.Refused(503, "Too many refreshes queued; try again later");
		}
		return job;
	}

	static String base(final String pRequestBase)
	{
		final String configured = System.getProperty(RefreshJobs.PROP_CONNECTORS_BASE);
		final String base = configured != null && !configured.trim().isEmpty() ? configured.trim() : pRequestBase;
		return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
	}

	private static void run(final Job pJob, final String pFeed, final String pBase, final List<String> pKeys)
	{
		pJob.status = "RUNNING";
		try
		{
			final String nlmApi = RefreshJobs.PAGED.get(pJob.source);
			if (nlmApi != null)
			{
				RefreshJobs.runPaged(pJob, pFeed, pBase, nlmApi);
			}
			else if (RefreshJobs.PER_KEY.containsKey(pJob.source))
			{
				RefreshJobs.runPerKey(pJob, pFeed, pBase, pKeys);
			}
			else
			{
				pJob.progress = "Calling the feed";
				RefreshJobs.add(pJob, RefreshJobs.sync(pJob, pBase, pFeed, null, 10000));
			}
			pJob.status = RefreshJobs.count(pJob, "errors") > 0 || !pJob.errors.isEmpty() ? "PARTIAL" : "OK";
			pJob.progress = "Done";
		}
		catch (final Exception ex)
		{
			pJob.status = "FAILED";
			pJob.errors.add(RefreshJobs.safe(ex.getMessage()));
		}
		finally
		{
			pJob.finishedAt = System.currentTimeMillis();
			pJob.credentials = null;
		}
	}

	/** An error every later call would repeat: authentication, permission, a missing feed, the bridge itself. Pure. */
	static boolean fatal(final String pMessage)
	{
		return pMessage != null && pMessage.matches("(?s)(HTTP 40[134]|connector bridge|.*[Pp]ermission|.*not allowed|.*No mapping).*");
	}

	private static void runPerKey(final Job pJob, final String pFeed, final String pBase, final List<String> pKeys) throws IOException
	{
		final List<String> keys = pJob.dryRun ? pKeys.subList(0, Math.min(5, pKeys.size())) : pKeys;
		int i = 0;
		int succeeded = 0;
		for (final String key : keys)
		{
			if (Thread.currentThread().isInterrupted())
			{
				throw new IOException("stopped");
			}
			i++;
			pJob.progress = "Key " + i + " of " + keys.size() + ": " + key;
			final String inputs = "SUBSTANCES".equals(pJob.source) ? "name=" + key : "search=product_ndc:\"" + key + "\";limit=1";
			try
			{
				RefreshJobs.add(pJob, RefreshJobs.sync(pJob, pBase, pFeed, inputs, 100));
				succeeded++;
			}
			catch (final IOException ex)
			{
				if (succeeded == 0 && RefreshJobs.fatal(ex.getMessage()))
				{
					throw ex; // the same refusal would follow for every key
				}
				if (pJob.errors.size() < 20)
				{
					pJob.errors.add(key + ": " + RefreshJobs.safe(ex.getMessage()));
				}
			}
		}
		if (succeeded == 0 && !keys.isEmpty())
		{
			throw new IOException("every call failed");
		}
		if (pJob.dryRun)
		{
			pJob.sample = "first " + keys.size() + " of " + pKeys.size() + " keys, one call each";
		}
	}

	private static void runPaged(final Job pJob, final String pFeed, final String pBase, final String pApi) throws IOException
	{
		pJob.progress = "Planning the pages with the source";
		final List<Object[]> parts = RefreshJobs.plan(pApi);
		long pages = 0;
		long total = 0;
		for (final Object[] part : parts)
		{
			pages += (((Integer) part[1]) + RefreshJobs.PAGE - 1) / RefreshJobs.PAGE;
			total += (Integer) part[1];
		}
		if (parts.isEmpty())
		{
			throw new IOException("the source returned no rows");
		}
		if (pJob.dryRun)
		{
			RefreshJobs.add(pJob, RefreshJobs.sync(pJob, pBase, pFeed, "terms=" + parts.get(0)[0] + ";offset=0", 10000));
			pJob.sample = "first page of " + pages + " (prefix " + parts.get(0)[0] + ") · " + total + " rows at the source in " + parts.size() + " prefixes";
			return;
		}
		long done = 0;
		for (final Object[] part : parts)
		{
			for (int offset = 0; offset < (Integer) part[1]; offset += RefreshJobs.PAGE)
			{
				if (Thread.currentThread().isInterrupted())
				{
					throw new IOException("stopped");
				}
				done++;
				pJob.progress = "Page " + done + " of " + pages + " · prefix " + part[0];
				try
				{
					RefreshJobs.add(pJob, RefreshJobs.sync(pJob, pBase, pFeed, "terms=" + part[0] + ";offset=" + offset, 10000));
				}
				catch (final IOException ex)
				{
					if (pJob.errors.size() < 20)
					{
						pJob.errors.add("prefix " + part[0] + " offset " + offset + ": " + RefreshJobs.safe(ex.getMessage()));
					}
				}
			}
		}
	}

	/** Code prefixes and their row counts, each under the NLM cap of 7,500 rows per search. */
	static List<Object[]> plan(final String pApi) throws IOException
	{
		final List<Object[]> out = new ArrayList<Object[]>();
		if ("icd10cm".equals(pApi))
		{
			for (char l = 'A'; l <= 'Z'; l++)
			{
				for (char d = '0'; d <= '9'; d++)
				{
					final String t = "" + l + d;
					final int n = RefreshJobs.nlmTotal(pApi, t);
					if (n == 0)
					{
						continue;
					}
					if (n < RefreshJobs.NLM_CAP)
					{
						out.add(new Object[] { t, Integer.valueOf(n) });
						continue;
					}
					for (final char x : "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray())
					{
						final int k = RefreshJobs.nlmTotal(pApi, t + x);
						if (k > 0)
						{
							out.add(new Object[] { t + x, Integer.valueOf(Math.min(k, RefreshJobs.NLM_CAP)) });
						}
					}
				}
			}
		}
		else
		{
			for (final char t : "abcdefghijklmnopqrstuvwxyz0123456789%[".toCharArray())
			{
				final int n = RefreshJobs.nlmTotal(pApi, String.valueOf(t));
				if (n > 0)
				{
					out.add(new Object[] { String.valueOf(t), Integer.valueOf(Math.min(n, RefreshJobs.NLM_CAP)) });
				}
			}
		}
		return out;
	}

	private static int nlmTotal(final String pApi, final String pTerms) throws IOException
	{
		final String base = System.getProperty(RefreshJobs.PROP_NLM_BASE, "https://clinicaltables.nlm.nih.gov/api");
		final String url = base + "/" + pApi + "/v3/search?terms=" + URLEncoder.encode(pTerms, "UTF-8") + "&count=1" + ("icd10cm".equals(pApi) ? "&sf=code" : "");
		final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
		connection.setConnectTimeout(10000);
		connection.setReadTimeout(30000);
		connection.setRequestProperty("Accept", "application/json");
		try
		{
			if (connection.getResponseCode() != 200)
			{
				throw new IOException("NLM API answered " + connection.getResponseCode());
			}
			final Object json = MiniJson.parse(RefreshJobs.read(connection.getInputStream()));
			final List<Object> array = MiniJson.array(json);
			return array.isEmpty() || !(array.get(0) instanceof Number) ? 0 : ((Number) array.get(0)).intValue();
		}
		finally
		{
			connection.disconnect();
		}
	}

	private static Map<String, Object> sync(final Job pJob, final String pBase, final String pFeed, final String pInputs, final int pMax) throws IOException
	{
		final Credentials bridgeCredentials = pJob.credentials;
		if (bridgeCredentials != null && bridgeCredentials.session != null && ConnectorsBridge.available())
		{
			return ConnectorsBridge.sync(bridgeCredentials.session, pFeed, pInputs, pMax, pJob.dryRun);
		}
		final Credentials credentials = pJob.credentials;
		if (credentials == null)
		{
			throw new IOException("credentials no longer available");
		}
		final StringBuilder url = new StringBuilder(pBase).append("/ebx-connectors/rest/v1/sync/").append(URLEncoder.encode(pFeed, "UTF-8"))
			.append("?max=").append(pMax);
		if (pJob.dryRun)
		{
			url.append("&dryRun=true");
		}
		if (pInputs != null)
		{
			url.append("&inputs=").append(URLEncoder.encode(pInputs, "UTF-8"));
		}
		final HttpURLConnection connection = (HttpURLConnection) new URL(url.toString()).openConnection();
		connection.setRequestMethod("POST");
		connection.setConnectTimeout(10000);
		connection.setReadTimeout(300000);
		connection.setInstanceFollowRedirects(false);
		connection.setRequestProperty("Accept", "application/json");
		connection.setRequestProperty("X-Requested-With", "ebx-reference-data");
		if (credentials.authorization != null && !credentials.authorization.isEmpty())
		{
			connection.setRequestProperty("Authorization", credentials.authorization);
		}
		if (credentials.cookie != null && !credentials.cookie.isEmpty())
		{
			connection.setRequestProperty("Cookie", credentials.cookie);
		}
		connection.setDoOutput(true);
		connection.getOutputStream().close();
		try
		{
			final int status = connection.getResponseCode();
			final InputStream body = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
			final String text = body == null ? "" : RefreshJobs.read(body);
			if (status >= 400)
			{
				String message = "HTTP " + status;
				try
				{
					message += RefreshJobs.errorText(text);
				}
				catch (final RuntimeException ex)
				{
					// not JSON
				}
				throw new IOException(message);
			}
			return MiniJson.object(MiniJson.parse(text));
		}
		finally
		{
			connection.disconnect();
		}
	}

	/** ": <message>" from an error body ({"error":…}, {"message":…} or the REST Toolkit's {"errors":[{"message":…}]}), at most 200 chars. */
	static String errorText(final String pBody)
	{
		String m = null;
		try
		{
			final Map<String, Object> body = MiniJson.object(MiniJson.parse(pBody));
			m = MiniJson.text(body, "error");
			if (m == null)
			{
				m = MiniJson.text(body, "message");
			}
			if (m == null && body.get("errors") instanceof List && !((List<?>) body.get("errors")).isEmpty())
			{
				m = MiniJson.text(MiniJson.object(((List<?>) body.get("errors")).get(0)), "message");
			}
		}
		catch (final RuntimeException ex)
		{
			m = pBody == null || pBody.trim().isEmpty() ? null : "(not JSON)";
		}
		if (m == null)
		{
			return "";
		}
		m = m.replaceAll("[\\p{Cntrl}]", " ").trim();
		return ": " + (m.length() > 200 ? m.substring(0, 200) + "…" : m);
	}

	private static void add(final Job pJob, final Map<String, Object> pResult)
	{
		for (final String k : new String[] { "count", "created", "updated", "noChange", "rejected", "skipped", "errors" })
		{
			final Object v = pResult.get(k);
			if (v instanceof Number)
			{
				pJob.counts.merge(k, Long.valueOf(((Number) v).longValue()), Long::sum);
			}
		}
		final Object samples = pResult.get("errorSamples");
		for (final Object sample : MiniJson.array(samples))
		{
			if (pJob.errors.size() < 20)
			{
				pJob.errors.add(RefreshJobs.safe(String.valueOf(sample)));
			}
		}
	}

	private static long count(final Job pJob, final String pKey)
	{
		final Long v = pJob.counts.get(pKey);
		return v == null ? 0 : v.longValue();
	}

	static String read(final InputStream pInput) throws IOException
	{
		try (InputStream input = pInput)
		{
			final ByteArrayOutputStream out = new ByteArrayOutputStream();
			final byte[] buffer = new byte[8192];
			int total = 0;
			for (int n = input.read(buffer); n > 0; n = input.read(buffer))
			{
				total += n;
				if (total > 32 * 1024 * 1024)
				{
					throw new IOException("answer larger than 32 MB");
				}
				out.write(buffer, 0, n);
			}
			return new String(out.toByteArray(), "UTF-8");
		}
	}

	/** A message without control characters and bounded, for job reports. */
	static String safe(final String pMessage)
	{
		final String m = pMessage == null ? "error" : pMessage.replaceAll("\\p{Cntrl}", " ");
		return m.length() > 300 ? m.substring(0, 300) + "…" : m;
	}
}
