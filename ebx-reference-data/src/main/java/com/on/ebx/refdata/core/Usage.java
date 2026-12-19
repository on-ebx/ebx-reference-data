package com.on.ebx.refdata.core;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.on.ebx.refdata.RefDataPaths;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.PrimaryKey;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Usage statistics: who calls the hub, through which channel, about which reference data, with what result.
 *
 * <p>{@link #record} is cheap and never fails the call it measures: the event goes into an in-memory queue (bounded:
 * beyond {@value #QUEUE_LIMIT} waiting events new ones are counted as dropped). A daemon thread writes the queue every
 * {@value #FLUSH_SECONDS} s into the usage dataset ({@value RefDataPaths#USAGE_DATASPACE} / {@value RefDataPaths#USAGE_DATASET},
 * kept apart from the governed master): one {@code UsageEvent} row per call and the {@code UsageDaily} totals. Calls older
 * than {@code ebx.refdata.usage.retentionDays} (default 30) are purged; the daily totals stay.
 *
 * <p>Recording is the module's own bookkeeping, written with the module's session; reading the statistics
 * ({@link #summary}) uses the caller's session and is for stewards and administrators. {@code -Debx.refdata.usage=false}
 * turns recording off.
 */
public final class Usage
{
	public static final String CHANNEL_REST = "REST";
	public static final String CHANNEL_MCP = "MCP";
	public static final String CHANNEL_PAGE = "PAGE";
	/** The X-RefHub-Consumer value the hub page sends: its calls are counted on channel PAGE. */
	public static final String PAGE_APPLICATION = "Hub page";
	public static final String NONE = "-";
	static final int QUEUE_LIMIT = 50000;
	static final int FLUSH_SECONDS = 30;
	static final int BATCH = 5000;

	public static final Path EVENT = Path.parse("/root/UsageEvent");
	public static final Path DAILY = Path.parse("/root/UsageDaily");
	static final Path ID = Path.parse("./id");
	static final Path AT = Path.parse("./at");
	static final Path DAY = Path.parse("./day");
	static final Path CONSUMER = Path.parse("./consumer");
	static final Path APPLICATION = Path.parse("./application");
	static final Path CHANNEL = Path.parse("./channel");
	static final Path OPERATION = Path.parse("./operation");
	static final Path TARGET = Path.parse("./target");
	static final Path OUTCOME = Path.parse("./outcome");
	static final Path STATUS = Path.parse("./status");
	static final Path DURATION = Path.parse("./durationMs");
	static final Path CALLS = Path.parse("./calls");
	static final Path REFUSED = Path.parse("./refused");
	static final Path ERRORS = Path.parse("./errors");
	static final Path TOTAL_MS = Path.parse("./totalMs");
	static final Path LAST_AT = Path.parse("./lastAt");

	/** One measured call. */
	public static final class Event
	{
		final Date at;
		final String consumer;
		final String application;
		final String channel;
		final String operation;
		final String target;
		final int status;
		final int durationMs;

		public Event(final Date pAt, final String pConsumer, final String pApplication, final String pChannel, final String pOperation,
			final String pTarget, final int pStatus, final int pDurationMs)
		{
			this.at = pAt;
			this.consumer = Usage.clean(pConsumer, 128, "anonymous");
			this.application = Usage.clean(pApplication, 128, Usage.NONE);
			this.channel = pChannel;
			this.operation = Usage.clean(pOperation, 64, Usage.NONE);
			this.target = Usage.clean(pTarget, 128, Usage.NONE);
			this.status = pStatus;
			this.durationMs = Math.max(0, pDurationMs);
		}

		public String outcome()
		{
			return Usage.outcome(this.status);
		}
	}

	private static final ConcurrentLinkedQueue<Event> QUEUE = new ConcurrentLinkedQueue<Event>();
	private static final AtomicInteger WAITING = new AtomicInteger();
	private static final AtomicLong DROPPED = new AtomicLong();
	private static final AtomicLong WRITTEN = new AtomicLong();
	private static final AtomicLong SEQUENCE = new AtomicLong();
	private static volatile ScheduledExecutorService flusher;
	private static volatile String lastError;
	private static volatile Date lastFlush;
	private static volatile Date lastPurge;

	private Usage()
	{
	}

	public static boolean enabled()
	{
		return !"false".equalsIgnoreCase(System.getProperty("ebx.refdata.usage", "true").trim());
	}

	static int retentionDays()
	{
		try
		{
			return Math.max(1, Integer.parseInt(System.getProperty("ebx.refdata.usage.retentionDays", "30").trim()));
		}
		catch (final NumberFormatException ex)
		{
			return 30;
		}
	}

	static String clean(final String pValue, final int pMax, final String pDefault)
	{
		if (pValue == null)
		{
			return pDefault;
		}
		final StringBuilder out = new StringBuilder();
		for (int i = 0; i < pValue.length() && out.length() < pMax; i++)
		{
			final char c = pValue.charAt(i);
			out.append(Character.isISOControl(c) ? ' ' : c);
		}
		final String text = out.toString().trim();
		return text.isEmpty() ? pDefault : text;
	}

	public static String outcome(final int pStatus)
	{
		return pStatus >= 500 ? "ERROR" : pStatus >= 400 ? "REFUSED" : "OK";
	}

	/** Records one call; never throws. */
	public static void record(final Event pEvent)
	{
		if (pEvent == null || !Usage.enabled())
		{
			return;
		}
		if (Usage.WAITING.incrementAndGet() > Usage.QUEUE_LIMIT)
		{
			Usage.WAITING.decrementAndGet();
			Usage.DROPPED.incrementAndGet();
			return;
		}
		Usage.QUEUE.add(pEvent);
	}

	/** Starts the writer (repository startup). */
	public static synchronized void start(final Repository pRepository, final Session pSession, final LoggingCategory pLog)
	{
		if (Usage.flusher != null || !Usage.enabled())
		{
			return;
		}
		final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
			final Thread thread = new Thread(r, "ebx-reference-data-usage");
			thread.setDaemon(true);
			return thread;
		});
		executor.scheduleWithFixedDelay(() -> {
			try
			{
				Usage.flush(pRepository, pSession);
				Usage.purgeDaily(pRepository, pSession);
			}
			catch (final Throwable ex)
			{
				Usage.lastError = String.valueOf(ex);
				pLog.warn("[refdata] usage statistics not written: " + ex);
			}
		}, Usage.FLUSH_SECONDS, Usage.FLUSH_SECONDS, TimeUnit.SECONDS);
		Usage.flusher = executor;
	}

	/** Stops the writer and writes what is waiting (repository shutdown). */
	public static synchronized void stop(final Repository pRepository, final Session pSession)
	{
		final ScheduledExecutorService executor = Usage.flusher;
		Usage.flusher = null;
		if (executor != null)
		{
			executor.shutdownNow();
		}
		if (pRepository != null && pSession != null)
		{
			try
			{
				Usage.flush(pRepository, pSession);
			}
			catch (final Throwable ex)
			{
				// shutting down: the waiting calls are lost
			}
		}
	}

	static Adaptation dataset(final Repository pRepository)
	{
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(RefDataPaths.USAGE_DATASPACE));
		return home == null || !home.isOpen() ? null : home.findAdaptationOrNull(AdaptationName.forName(RefDataPaths.USAGE_DATASET));
	}

	static Date day(final Date pAt)
	{
		final Calendar calendar = Calendar.getInstance(TimeZone.getDefault());
		calendar.setTime(pAt);
		calendar.set(Calendar.HOUR_OF_DAY, 0);
		calendar.set(Calendar.MINUTE, 0);
		calendar.set(Calendar.SECOND, 0);
		calendar.set(Calendar.MILLISECOND, 0);
		return calendar.getTime();
	}

	static String dayKey(final Date pDay)
	{
		final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
		return format.format(pDay);
	}

	/** Writes up to {@value #BATCH} waiting calls and their daily totals in one transaction. */
	public static int flush(final Repository pRepository, final Session pSession)
	{
		if (Usage.QUEUE.isEmpty())
		{
			return 0;
		}
		final Adaptation usage = Usage.dataset(pRepository);
		if (usage == null)
		{
			return 0;
		}
		final List<Event> events = new ArrayList<Event>();
		Event event;
		while (events.size() < Usage.BATCH && (event = Usage.QUEUE.poll()) != null)
		{
			Usage.WAITING.decrementAndGet();
			events.add(event);
		}
		if (events.isEmpty())
		{
			return 0;
		}
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, usage.getHome()).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				pContext.setTriggerActivation(false);
				pContext.setHistoryActivation(false);
				Usage.write(pContext, usage, events);
			}
		});
		if (result.hasFailed())
		{
			Usage.lastError = result.getExceptionFullMessage(Locale.ENGLISH);
			Usage.DROPPED.addAndGet(events.size());
			return 0;
		}
		Usage.WRITTEN.addAndGet(events.size());
		Usage.lastFlush = new Date();
		Usage.lastError = null;
		return events.size();
	}

	static void write(final ProcedureContext pContext, final Adaptation pUsage, final List<Event> pEvents) throws Exception
	{
		final AdaptationTable eventTable = pUsage.getTable(Usage.EVENT);
		final AdaptationTable dailyTable = pUsage.getTable(Usage.DAILY);
		final Map<String, long[]> totals = new LinkedHashMap<String, long[]>();
		final Map<String, Event> samples = new HashMap<String, Event>();
		final SimpleDateFormat stamp = new SimpleDateFormat("yyyyMMddHHmmssSSS", Locale.ROOT);
		for (final Event e : pEvents)
		{
			final ValueContextForUpdate v = pContext.getContextForNewOccurrence(eventTable);
			v.setValue("E" + stamp.format(e.at) + "-" + (Usage.SEQUENCE.incrementAndGet() % 1000000), Usage.ID);
			v.setValue(e.at, Usage.AT);
			v.setValue(Usage.day(e.at), Usage.DAY);
			v.setValue(e.consumer, Usage.CONSUMER);
			v.setValue(Usage.NONE.equals(e.application) ? null : e.application, Usage.APPLICATION);
			v.setValue(e.channel, Usage.CHANNEL);
			v.setValue(e.operation, Usage.OPERATION);
			v.setValue(e.target, Usage.TARGET);
			v.setValue(e.outcome(), Usage.OUTCOME);
			v.setValue(Integer.valueOf(e.status), Usage.STATUS);
			v.setValue(Integer.valueOf(e.durationMs), Usage.DURATION);
			pContext.doCreateOccurrence(v, eventTable);
			final String key = Usage.dayKey(Usage.day(e.at)) + "|" + e.consumer + "|" + e.application + "|" + e.channel + "|" + e.operation + "|"
				+ e.target;
			long[] t = totals.get(key);
			if (t == null)
			{
				t = new long[5];
				totals.put(key, t);
				samples.put(key, e);
			}
			t[0]++;
			if ("REFUSED".equals(e.outcome()))
			{
				t[1]++;
			}
			if ("ERROR".equals(e.outcome()))
			{
				t[2]++;
			}
			t[3] += e.durationMs;
			t[4] = Math.max(t[4], e.at.getTime());
		}
		for (final Map.Entry<String, long[]> entry : totals.entrySet())
		{
			final Event e = samples.get(entry.getKey());
			final long[] t = entry.getValue();
			final Date day = Usage.day(e.at);
			final PrimaryKey key = dailyTable.computePrimaryKey(new Object[] { day, e.consumer, e.application, e.channel, e.operation, e.target });
			final Adaptation existing = dailyTable.lookupAdaptationByPrimaryKey(key);
			final ValueContextForUpdate v = existing == null ? pContext.getContextForNewOccurrence(dailyTable) : pContext.getContext(existing.getAdaptationName());
			if (existing == null)
			{
				v.setValue(day, Usage.DAY);
				v.setValue(e.consumer, Usage.CONSUMER);
				v.setValue(e.application, Usage.APPLICATION);
				v.setValue(e.channel, Usage.CHANNEL);
				v.setValue(e.operation, Usage.OPERATION);
				v.setValue(e.target, Usage.TARGET);
			}
			v.setValue(Integer.valueOf(Usage.number(existing, Usage.CALLS) + (int) t[0]), Usage.CALLS);
			v.setValue(Integer.valueOf(Usage.number(existing, Usage.REFUSED) + (int) t[1]), Usage.REFUSED);
			v.setValue(Integer.valueOf(Usage.number(existing, Usage.ERRORS) + (int) t[2]), Usage.ERRORS);
			final Object previousMs = existing == null ? null : existing.get(Usage.TOTAL_MS);
			v.setValue(java.math.BigDecimal.valueOf((previousMs instanceof Number ? ((Number) previousMs).longValue() : 0L) + t[3]), Usage.TOTAL_MS);
			v.setValue(new Date(t[4]), Usage.LAST_AT);
			if (existing == null)
			{
				pContext.doCreateOccurrence(v, dailyTable);
			}
			else
			{
				pContext.doModifyContent(existing, v);
			}
		}
	}

	static int number(final Adaptation pRecord, final Path pPath)
	{
		if (pRecord == null)
		{
			return 0;
		}
		final Object value = pRecord.get(pPath);
		return value instanceof Number ? ((Number) value).intValue() : 0;
	}

	/** Deletes the calls older than the retention, at most once an hour and {@value #BATCH} rows at a time. */
	static void purgeDaily(final Repository pRepository, final Session pSession)
	{
		final Date now = new Date();
		if (Usage.lastPurge != null && now.getTime() - Usage.lastPurge.getTime() < 3600000L)
		{
			return;
		}
		Usage.lastPurge = now;
		final Adaptation usage = Usage.dataset(pRepository);
		if (usage == null)
		{
			return;
		}
		final Calendar limit = Calendar.getInstance();
		limit.setTime(Usage.day(now));
		limit.add(Calendar.DAY_OF_MONTH, -Usage.retentionDays());
		final String predicate = "date-less-than(./day, '" + Usage.dayKey(limit.getTime()) + "')";
		ProgrammaticService.createForSession(pSession, usage.getHome()).execute(new Procedure()
		{
			@Override
			public void execute(final ProcedureContext pContext) throws Exception
			{
				pContext.setAllPrivileges(true);
				pContext.setTriggerActivation(false);
				pContext.setHistoryActivation(false);
				final RequestResult old = usage.getTable(Usage.EVENT).createRequestResult(predicate);
				try
				{
					int deleted = 0;
					Adaptation record;
					while (deleted < Usage.BATCH && (record = old.nextAdaptation()) != null)
					{
						pContext.doDelete(record.getAdaptationName(), false);
						deleted++;
					}
				}
				finally
				{
					old.close();
				}
			}
		});
	}

	/** State of the recorder, for /v1/status and the hub page. */
	public static Map<String, Object> state(final Repository pRepository)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("enabled", Boolean.valueOf(Usage.enabled()));
		out.put("installed", Boolean.valueOf(pRepository != null && Usage.dataset(pRepository) != null));
		out.put("dataspace", RefDataPaths.USAGE_DATASPACE);
		out.put("dataset", RefDataPaths.USAGE_DATASET);
		out.put("retentionDays", Integer.valueOf(Usage.retentionDays()));
		out.put("waiting", Integer.valueOf(Usage.WAITING.get()));
		out.put("written", Long.valueOf(Usage.WRITTEN.get()));
		out.put("dropped", Long.valueOf(Usage.DROPPED.get()));
		out.put("lastFlush", Usage.lastFlush);
		out.put("lastError", Usage.lastError);
		return out;
	}

	/** The dimensions a summary can group by. */
	public static final List<String> DIMENSIONS = Collections.unmodifiableList(java.util.Arrays.asList("consumer", "application", "channel",
		"operation", "target", "day"));

	/**
	 * Calls over the last {@code pDays} days (1 to 366), read from the daily totals with the caller's session: totals, the
	 * top {@code pTop} values of the dimension {@code pBy}, calls per day, and the reference domains nobody called.
	 * Stewards and administrators only.
	 */
	public static Map<String, Object> summary(final Repository pRepository, final Session pSession, final Adaptation pHub, final int pDays,
		final String pBy, final int pTop)
	{
		if (!com.on.ebx.refdata.governance.Governance.isSteward(pSession))
		{
			throw new HubData.Refused(403, "Usage statistics are for reference data stewards and administrators");
		}
		final String by = pBy == null || pBy.trim().isEmpty() ? "target" : pBy.trim();
		if (!Usage.DIMENSIONS.contains(by))
		{
			throw new HubData.Refused(400, "by: one of " + Usage.DIMENSIONS);
		}
		final int days = Math.max(1, Math.min(366, pDays));
		final int top = Math.max(1, Math.min(200, pTop));
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("recorder", Usage.state(pRepository));
		out.put("days", Integer.valueOf(days));
		out.put("by", by);
		final Adaptation usage = Usage.dataset(pRepository);
		if (usage == null)
		{
			out.put("message", "The usage dataset is not installed yet: it is created when EBX starts with this module.");
			return out;
		}
		final Calendar from = Calendar.getInstance();
		from.setTime(Usage.day(new Date()));
		from.add(Calendar.DAY_OF_MONTH, -(days - 1));
		final Request request = usage.getTable(Usage.DAILY).createRequest();
		request.setXPathFilter("date-greater-than(./day, '" + Usage.dayKey(new Date(from.getTimeInMillis() - 86400000L)) + "')");
		request.setSession(pSession);
		final Map<String, long[]> groups = new HashMap<String, long[]>();
		final Map<String, long[]> perDay = new java.util.TreeMap<String, long[]>();
		final Set<String> consumers = new LinkedHashSet<String>();
		final Set<String> targets = new LinkedHashSet<String>();
		long calls = 0;
		long refused = 0;
		long errors = 0;
		long totalMs = 0;
		final RequestResult result = request.execute();
		try
		{
			Adaptation row;
			while ((row = result.nextAdaptation()) != null)
			{
				final int c = Usage.number(row, Usage.CALLS);
				final int r = Usage.number(row, Usage.REFUSED);
				final int e = Usage.number(row, Usage.ERRORS);
				final Object ms = row.get(Usage.TOTAL_MS);
				final long m = ms instanceof Number ? ((Number) ms).longValue() : 0L;
				calls += c;
				refused += r;
				errors += e;
				totalMs += m;
				consumers.add(row.getString(Usage.CONSUMER));
				targets.add(row.getString(Usage.TARGET));
				final String dayText = Usage.dayKey((Date) row.get(Usage.DAY));
				final String group = "day".equals(by) ? dayText : row.getString(Path.parse("./" + by));
				for (final Map.Entry<String, long[]> bucket : java.util.Arrays.asList(
					new java.util.AbstractMap.SimpleEntry<String, long[]>(group, groups.computeIfAbsent(group, k -> new long[4])),
					new java.util.AbstractMap.SimpleEntry<String, long[]>(dayText, perDay.computeIfAbsent(dayText, k -> new long[4]))))
				{
					final long[] t = bucket.getValue();
					t[0] += c;
					t[1] += r;
					t[2] += e;
					t[3] += m;
				}
			}
		}
		finally
		{
			result.close();
		}
		final Map<String, Object> totals = new LinkedHashMap<String, Object>();
		totals.put("calls", Long.valueOf(calls));
		totals.put("refused", Long.valueOf(refused));
		totals.put("errors", Long.valueOf(errors));
		totals.put("averageMs", calls == 0 ? null : Long.valueOf(totalMs / calls));
		totals.put("consumers", Integer.valueOf(consumers.size()));
		totals.put("referenceData", Integer.valueOf(targets.size()));
		out.put("totals", totals);
		final List<Map.Entry<String, long[]>> sorted = new ArrayList<Map.Entry<String, long[]>>(groups.entrySet());
		Collections.sort(sorted, new Comparator<Map.Entry<String, long[]>>()
		{
			@Override
			public int compare(final Map.Entry<String, long[]> pA, final Map.Entry<String, long[]> pB)
			{
				return "day".equals(by) ? pA.getKey().compareTo(pB.getKey()) : Long.compare(pB.getValue()[0], pA.getValue()[0]);
			}
		});
		final List<Object> rows = new ArrayList<Object>();
		for (final Map.Entry<String, long[]> entry : sorted.subList(0, Math.min(top, sorted.size())))
		{
			rows.add(Usage.row(by, entry.getKey(), entry.getValue()));
		}
		out.put("top", rows);
		final List<Object> series = new ArrayList<Object>();
		for (final Map.Entry<String, long[]> entry : perDay.entrySet())
		{
			series.add(Usage.row("day", entry.getKey(), entry.getValue()));
		}
		out.put("perDay", series);
		out.put("unusedDomains", Usage.unused(pHub, targets));
		return out;
	}

	static Map<String, Object> row(final String pBy, final String pKey, final long[] pTotals)
	{
		final Map<String, Object> row = new LinkedHashMap<String, Object>();
		row.put(pBy, pKey);
		row.put("calls", Long.valueOf(pTotals[0]));
		row.put("refused", Long.valueOf(pTotals[1]));
		row.put("errors", Long.valueOf(pTotals[2]));
		row.put("averageMs", pTotals[0] == 0 ? null : Long.valueOf(pTotals[3] / pTotals[0]));
		return row;
	}

	/** Registered reference domains no call named in the window: candidates for review or retirement. */
	static List<String> unused(final Adaptation pHub, final Set<String> pCalled)
	{
		final List<String> out = new ArrayList<String>();
		if (pHub == null)
		{
			return out;
		}
		for (final Adaptation domain : com.on.ebx.refdata.crosswalk.CatalogLinks.referenceDomainsOf(pHub))
		{
			final String id = domain.getString(Path.parse("./id"));
			final String table = domain.getString(Path.parse("./hubTable"));
			if (id != null && !pCalled.contains(id) && (table == null || !pCalled.contains(table)))
			{
				out.add(id);
			}
		}
		return out;
	}

	/** Calls naming each target over the last 30 days (catalog popularity: Asset.queryCount30d). */
	public static Map<String, Long> callsByTarget30d(final Repository pRepository)
	{
		final Map<String, Long> out = new HashMap<String, Long>();
		final Adaptation usage = Usage.dataset(pRepository);
		if (usage == null)
		{
			return out;
		}
		final Calendar from = Calendar.getInstance();
		from.setTime(Usage.day(new Date()));
		from.add(Calendar.DAY_OF_MONTH, -30);
		final RequestResult result = usage.getTable(Usage.DAILY).createRequestResult("date-greater-than(./day, '" + Usage.dayKey(from.getTime()) + "')");
		try
		{
			Adaptation row;
			while ((row = result.nextAdaptation()) != null)
			{
				final String target = row.getString(Usage.TARGET);
				final Long previous = out.get(target);
				out.put(target, Long.valueOf((previous == null ? 0L : previous.longValue()) + Usage.number(row, Usage.CALLS)));
			}
		}
		finally
		{
			result.close();
		}
		return out;
	}
}
