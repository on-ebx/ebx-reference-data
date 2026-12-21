package com.on.ebx.refdata.crosswalk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.on.ebx.refdata.core.ConnectorsBridge;
import com.on.ebx.refdata.core.HubData;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Reference data the organisation subscribes to (a paid API, a licensed file), onboarded without a developer.
 * <ul>
 * <li>A connector accelerator feed (label {@code RefHub:...}) loads the provider's list, either straight into the crosswalk
 * values of the domain or into a table of its own dataset (wide records); the provider's key stays in the connector.</li>
 * <li>{@link #simulate}: the dry run a registration must pass (0 errors) before it is submitted.</li>
 * <li>{@link #activate}: after approval, the feed is registered as a hub source ({@value #SOURCE_PREFIX}&lt;domain&gt;: it
 * shows on the Sources tab with its freshness, Simulate and Refresh now), runs once, and the values are indexed.</li>
 * <li>Every later refresh of that source indexes the values again ({@link #reindexAfter}): values the provider dropped are
 * retired, never deleted.</li>
 * <li>{@link #mayDistribute}: the licence decides which applications the list may be sent to.</li>
 * </ul>
 */
public final class Subscriptions
{
	public static final String SOURCE_PREFIX = "SUB_";
	static final List<String> CADENCES = Arrays.asList("DAILY", "WEEKLY", "MONTHLY", "QUARTERLY", "ON_DEMAND");
	static final List<String> REDISTRIBUTION = Arrays.asList("Allowed", "Entitled", "Internal");

	private Subscriptions()
	{
	}

	/** The feed's id from its label (ids differ from one server to the next). */
	static String feedId(final Session pSession, final String pFeed)
	{
		if (pFeed.matches("[0-9]+"))
		{
			return pFeed;
		}
		final Map<String, Object> list;
		try
		{
			list = ConnectorsBridge.call(pSession, "connectors_mappings_list", new LinkedHashMap<String, Object>());
		}
		catch (final java.io.IOException ex)
		{
			throw new HubData.Refused(502, "The connector feeds could not be listed: " + ex.getMessage());
		}
		for (final Object v : list.values())
		{
			if (v instanceof List)
			{
				for (final Object m : (List<?>) v)
				{
					if (m instanceof Map && pFeed.equals(String.valueOf(((Map<?, ?>) m).get("label"))))
					{
						return String.valueOf(((Map<?, ?>) m).get("id"));
					}
				}
			}
		}
		throw new HubData.Refused(404, "No connector feed labelled " + pFeed + ": create it in the connector accelerator first (its key or password stays there)");
	}

	/** Runs the feed: a dry run reads the provider and writes nothing. Counts only, never the records. */
	public static Map<String, Object> run(final Session pSession, final String pFeed, final boolean pDryRun)
	{
		if (pFeed == null || !pFeed.matches("[A-Za-z0-9 :_./()\\-]{1,200}"))
		{
			throw new HubData.Refused(400, "feed: the label of a connector accelerator feed, e.g. RefHub: Provider industry codes");
		}
		if (!ConnectorsBridge.available())
		{
			throw new HubData.Refused(503, "The connector accelerator is not started on this server");
		}
		final String id = Subscriptions.feedId(pSession, pFeed);
		final Map<String, Object> run;
		try
		{
			run = ConnectorsBridge.sync(pSession, id, null, Crosswalk.MAX_LOAD * 10, pDryRun);
		}
		catch (final java.io.IOException ex)
		{
			throw new HubData.Refused(502, "Feed " + pFeed + ": " + ex.getMessage());
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("feed", pFeed);
		out.put("feedId", id);
		out.put("dryRun", Boolean.valueOf(pDryRun));
		for (final String k : new String[] { "status", "count", "created", "updated", "unchanged", "errors", "skipped", "truncated", "message", "error" })
		{
			if (run.containsKey(k))
			{
				out.put(k, run.get(k));
			}
		}
		return out;
	}

	public static int errors(final Map<String, Object> pRun)
	{
		final Object e = pRun.get("errors");
		if (e instanceof Number)
		{
			return ((Number) e).intValue();
		}
		return e instanceof List ? ((List<?>) e).size() : pRun.get("error") != null ? 1 : 0;
	}

	/** One line for the registration's Simulation field and the steward's compare view. */
	static String summary(final Map<String, Object> pRun)
	{
		return "Dry run of " + pRun.get("feed") + " on " + new Date() + ": " + pRun.get("count") + " records read, " + pRun.get("created") + " new, "
			+ pRun.get("updated") + " to update, " + Subscriptions.errors(pRun) + " error(s)" + (pRun.get("error") != null ? " (" + pRun.get("error") + ")" : "");
	}

	/**
	 * After approval: registers the hub source, runs the feed once, indexes the values. Returns what was done; a failure is
	 * reported, not thrown (the domain stays registered, the source can be refreshed from the Sources tab).
	 */
	static String activate(final Repository pRepository, final Session pSession, final Adaptation pHub, final String pDomainId)
	{
		final Adaptation d = XwPaths.domain(pHub, pDomainId);
		if (d == null || !"Subscription".equals(d.getString(XwPaths.SOURCE)))
		{
			return null;
		}
		final List<String> done = new ArrayList<String>();
		final String sourceId = Subscriptions.SOURCE_PREFIX + pDomainId.replaceAll("[^A-Za-z0-9_]", "_");
		try
		{
			final String feedId = Subscriptions.feedId(pSession, d.getString(XwPaths.FEED));
			final ProcedureResult written = ProgrammaticService.createForSession(pSession, pHub.getHome()).execute(pContext -> {
				pContext.setAllPrivileges(true);
				final AdaptationTable sources = pHub.getTable(Path.parse("/root/ReferenceSource"));
				final Adaptation existing = sources.lookupAdaptationByPrimaryKey(sources.computePrimaryKey(new Object[] { sourceId }));
				final ValueContextForUpdate v = existing == null ? pContext.getContextForNewOccurrence(sources) : pContext.getContext(existing.getAdaptationName());
				Subscriptions.set(v, sources, "id", sourceId);
				Subscriptions.set(v, sources, "label", d.getString(XwPaths.LABEL) + " (subscription)");
				Subscriptions.set(v, sources, "publisher", d.getString(XwPaths.PUBLISHER));
				Subscriptions.set(v, sources, "standard", d.getString(XwPaths.STANDARD));
				Subscriptions.set(v, sources, "targetTable", "/root/" + XwPaths.REFERENCE_VALUE);
				Subscriptions.set(v, sources, "connector", d.getString(XwPaths.FEED));
				Subscriptions.set(v, sources, "mappingId", Integer.valueOf(feedId));
				Subscriptions.set(v, sources, "active", Boolean.TRUE);
				Subscriptions.set(v, sources, "refreshOrder", Integer.valueOf(900));
				final String cadence = d.getString(XwPaths.CADENCE);
				Subscriptions.set(v, sources, "cadence", cadence == null || "ON_DEMAND".equals(cadence) ? null : cadence);
				Subscriptions.set(v, sources, "license", Subscriptions.cut(d.getString(XwPaths.LICENCE), 500));
				Subscriptions.set(v, sources, "description", "Subscription of crosswalk domain " + pDomainId + (d.getString(XwPaths.HUB_TABLE) == null ? ""
					: ", indexed from " + (d.getString(XwPaths.SOURCE_DATASET) == null ? "" : d.getString(XwPaths.SOURCE_DATASET) + "/") + d.getString(XwPaths.HUB_TABLE)));
				if (existing == null)
				{
					pContext.doCreateOccurrence(v, sources);
				}
				else
				{
					pContext.doModifyContent(existing, v);
				}
			});
			done.add(written.hasFailed() ? "hub source not recorded (" + written.getExceptionFullMessage(Locale.ENGLISH) + ")" : "hub source " + sourceId);
			// the steward approved this subscription: its first load is the module's work, not a direct edit of the master
			@SuppressWarnings("unchecked")
			final Map<String, Object>[] holder = new Map[1];
			com.on.ebx.refdata.governance.Governance.asModule(() -> holder[0] = Subscriptions.run(pSession, d.getString(XwPaths.FEED), false));
			final Map<String, Object> run = holder[0];
			done.add("first load: " + run.get("count") + " records, " + Subscriptions.errors(run) + " error(s)");
			if (d.getString(XwPaths.HUB_TABLE) != null)
			{
				@SuppressWarnings("unchecked")
				final Map<String, Object>[] synced = new Map[1];
				com.on.ebx.refdata.governance.Governance
					.asModule(() -> synced[0] = Subscriptions.crosswalk(pRepository, pSession, pHub).privileged().syncHub(pDomainId));
				final Map<String, Object> sync = synced[0];
				done.add(sync.get("created") + " values indexed");
			}
		}
		catch (final RuntimeException ex)
		{
			done.add("activation incomplete: " + ex.getMessage() + " (refresh source " + sourceId + " from the Sources tab once fixed)");
		}
		return String.join(", ", done);
	}

	static Crosswalk crosswalk(final Repository pRepository, final Session pSession, final Adaptation pHub)
	{
		return new Crosswalk(HubData.open(pRepository, pSession, pHub.getHome().getKey().getName(), pHub.getAdaptationName().getStringName(), Locale.ENGLISH),
			Locale.ENGLISH);
	}

	/** After a refresh of a subscription source: index the domain's values again (when the feed loads a table of its own). */
	public static Runnable reindexAfter(final HubData pHub, final String pSourceId)
	{
		final Adaptation hub = pHub.dataset();
		final String suffix = pSourceId.substring(Subscriptions.SOURCE_PREFIX.length());
		final Session session = pHub.session();
		final Repository repository = hub.getHome().getRepository();
		return () -> {
			for (final Adaptation d : CatalogLinks.referenceDomains(hub))
			{
				final String id = d.getString(XwPaths.ID);
				if (id != null && id.replaceAll("[^A-Za-z0-9_]", "_").equals(suffix) && d.getString(XwPaths.HUB_TABLE) != null)
				{
					Subscriptions.crosswalk(repository, session, hub).syncHub(id);
				}
			}
		};
	}

	/**
	 * The licence decides where the list may go: Allowed: anywhere; Entitled: only the applications it names; Internal:
	 * nowhere outside EBX. Null when allowed, else the reason.
	 */
	public static String mayDistribute(final Adaptation pDomain, final String pApplication)
	{
		final String rule = pDomain.getString(XwPaths.REDISTRIBUTION);
		if (rule == null || "Allowed".equals(rule))
		{
			return null;
		}
		final String id = pDomain.getString(XwPaths.ID);
		if ("Internal".equals(rule))
		{
			return id + " is licensed for internal use in EBX only: it is not sent to applications (" + Subscriptions.cut(pDomain.getString(XwPaths.LICENCE), 200) + ")";
		}
		final String entitled = pDomain.getString(XwPaths.ENTITLED);
		if (entitled != null && pApplication != null)
		{
			for (final String a : entitled.split("\\s*,\\s*"))
			{
				if (a.equalsIgnoreCase(pApplication.trim()))
				{
					return null;
				}
			}
		}
		return id + " is licensed for " + (entitled == null ? "no application" : entitled) + " only: " + pApplication + " is not entitled";
	}

	/** The subscription facts shown with a domain. */
	public static Map<String, Object> describe(final Adaptation pDomain)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("source", pDomain.getString(XwPaths.SOURCE));
		if (!"Subscription".equals(pDomain.getString(XwPaths.SOURCE)) && !"Linked".equals(pDomain.getString(XwPaths.SOURCE)))
		{
			return out;
		}
		out.put("dataspace", pDomain.getString(XwPaths.SOURCE_DATASPACE));
		out.put("dataset", pDomain.getString(XwPaths.SOURCE_DATASET));
		out.put("table", pDomain.getString(XwPaths.HUB_TABLE));
		out.put("feed", pDomain.getString(XwPaths.FEED));
		out.put("cadence", pDomain.getString(XwPaths.CADENCE));
		out.put("provider", pDomain.getString(XwPaths.PUBLISHER));
		out.put("licence", pDomain.getString(XwPaths.LICENCE));
		out.put("redistribution", pDomain.getString(XwPaths.REDISTRIBUTION));
		out.put("entitledApplications", pDomain.getString(XwPaths.ENTITLED));
		out.put("renewal", pDomain.get(XwPaths.RENEWAL));
		final String warning = Subscriptions.renewalWarning(pDomain.get(XwPaths.RENEWAL), pDomain.getString(XwPaths.COST_OWNER), new Date());
		if (warning != null)
		{
			out.put("renewalWarning", warning);
		}
		out.put("costOwner", pDomain.getString(XwPaths.COST_OWNER));
		out.put("lastIndexed", pDomain.get(XwPaths.LAST_SYNC));
		out.put("lastIndexing", pDomain.getString(XwPaths.LAST_SYNC_RESULT));
		return out;
	}

	/** Days before a licence renewal date when the hub starts to warn. */
	static final int RENEWAL_NOTICE_DAYS = 60;

	/**
	 * A warning when the licence renews within {@value #RENEWAL_NOTICE_DAYS} days or has lapsed (null otherwise): the cost
	 * owner has to renew it, or the list stops being refreshed lawfully.
	 */
	static String renewalWarning(final Object pRenewal, final String pCostOwner, final Date pToday)
	{
		if (!(pRenewal instanceof Date))
		{
			return null;
		}
		final double day = 24d * 60d * 60d * 1000d;
		final long diff = ((Date) pRenewal).getTime() - pToday.getTime();
		final long days = (long) Math.ceil(diff / day);
		final String who = pCostOwner == null ? "the cost owner" : pCostOwner;
		if (diff < 0)
		{
			return "Licence lapsed " + Math.max(1L, (long) Math.floor(-diff / day)) + " day(s) ago: " + who + " must renew it before the list is refreshed or sent again";
		}
		if (days <= Subscriptions.RENEWAL_NOTICE_DAYS)
		{
			return "Licence renews in " + days + " day(s): " + who + " to renew";
		}
		return null;
	}

	static void set(final ValueContextForUpdate pValues, final AdaptationTable pTable, final String pField, final Object pValue)
	{
		if (pTable.getTableOccurrenceRootNode().getNode(Path.parse("./" + pField)) != null)
		{
			pValues.setValue(pValue, Path.parse("./" + pField));
		}
	}

	static String cut(final String pText, final int pMax)
	{
		return pText == null ? null : pText.length() <= pMax ? pText : pText.substring(0, pMax - 1) + "…";
	}
}
