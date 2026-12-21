package com.on.ebx.refdata.core;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.on.ebx.refdata.RefDataPaths;
import com.on.ebx.refdata.RefDataVersion;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.RequestSortCriteria;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.Session;

/**
 * The operations of the Reference Data Hub, shared by the REST API ({@code /rest/v1}) and the MCP server
 * ({@code /rest/mcp}), so both expose the same behaviour, checks and permissions. Every operation runs with the
 * caller's session.
 */
public final class RefDataService
{
	private static final long SOURCES_TTL_MS = 30_000L;
	private static final Map<String, Object[]> SOURCES_CACHE = new ConcurrentHashMap<String, Object[]>();

	private final Repository repository;
	private final Session session;
	private final Locale locale;
	private final String dataspace;
	private final String datasetName;
	private HubData hub;

	public RefDataService(final Repository pRepository, final Session pSession, final Locale pLocale, final String pDataspace, final String pDataset)
	{
		this.repository = pRepository;
		this.session = pSession;
		this.locale = pLocale == null ? Locale.ENGLISH : pLocale;
		this.dataspace = pDataspace == null || pDataspace.isEmpty() ? RefDataPaths.DATASPACE : pDataspace;
		this.datasetName = pDataset == null || pDataset.isEmpty() ? RefDataPaths.DATASET : pDataset;
	}

	private HubData hub()
	{
		if (this.hub == null)
		{
			this.hub = HubData.open(this.repository, this.session, this.dataspace, this.datasetName, this.locale);
		}
		return this.hub;
	}

	public Session session()
	{
		return this.session;
	}

	// ---------------------------------------------------------------- status

	public Map<String, Object> status()
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("module", RefDataPaths.MODULE);
		out.put("version", RefDataVersion.VERSION);
		out.put("commit", RefDataVersion.COMMIT);
		out.put("buildTime", RefDataVersion.BUILD_TIME);
		out.put("fromModifiedTree", Boolean.valueOf(RefDataVersion.fromModifiedTree()));
		final AdaptationHome home = this.repository.lookupHome(HomeKey.forBranchName(this.dataspace));
		final Adaptation dataset = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(this.datasetName));
		final AdaptationHome manager = this.repository.lookupHome(HomeKey.forBranchName("ebx-manager"));
		final Map<String, Object> install = new LinkedHashMap<String, Object>();
		install.put("dataspace", Boolean.valueOf(home != null));
		install.put("dataset", Boolean.valueOf(dataset != null));
		install.put("perspective", Boolean.valueOf(manager != null && manager.findAdaptationOrNull(AdaptationName.forName("ReferenceDataHub")) != null));
		out.put("installation", install);
		// the data model the dataset runs on: the module's own (module:ebx-reference-data:...) or a DMA publication
		out.put("dataModel", dataset == null ? null : String.valueOf(dataset.getSchemaLocation()));
		out.put("dataspace", this.dataspace);
		out.put("dataset", this.datasetName);
		out.put("user", this.session.getUserReference().getUserId());
		out.put("administrator", Boolean.valueOf(this.session.isUserInRole(Profile.ADMINISTRATOR)));
		out.put("lookupTypes", HubData.lookupTypes());
		out.put("usage", Usage.state(this.repository));
		out.put("insight", com.on.ebx.refdata.insight.Insight.status());
		return out;
	}

	// ---------------------------------------------------------------- sources

	/** The data sources with their freshness and record counts (cached 30 s per dataset and user). */
	public List<Map<String, Object>> sources()
	{
		final HubData hub = this.hub();
		final String cacheKey = hub.dataset().toPublicReference() + "|" + this.session.getUserReference().getUserId();
		final Object[] cached = RefDataService.SOURCES_CACHE.get(cacheKey);
		if (cached != null && System.currentTimeMillis() - ((Long) cached[0]).longValue() < RefDataService.SOURCES_TTL_MS)
		{
			@SuppressWarnings("unchecked")
			final List<Map<String, Object>> list = (List<Map<String, Object>>) cached[1];
			return list;
		}
		final List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
		final AdaptationTable sources = hub.table("ReferenceSource");
		for (final Adaptation row : hub.all(sources, null, 500))
		{
			out.add(this.source(hub, row));
		}
		out.sort((a, b) -> Integer.compare(RefDataService.order(a), RefDataService.order(b)));
		RefDataService.SOURCES_CACHE.put(cacheKey, new Object[] { Long.valueOf(System.currentTimeMillis()), out });
		return out;
	}

	private static int order(final Map<String, Object> pSource)
	{
		final Object o = pSource.get("refreshOrder");
		return o instanceof Number ? ((Number) o).intValue() : Integer.MAX_VALUE;
	}

	public Map<String, Object> source(final String pId)
	{
		if (!Checks.matches(Checks.SOURCE_ID, pId))
		{
			throw new HubData.Refused(400, "Invalid source id");
		}
		final HubData hub = this.hub();
		return this.source(hub, hub.record(hub.table("ReferenceSource"), pId));
	}

	private Map<String, Object> source(final HubData pHub, final Adaptation pRow)
	{
		final Map<String, Object> out = pHub.record(pRow, false);
		final String target = String.valueOf(pRow.get(Path.parse("./targetTable")));
		final String table = target.startsWith("/root/") ? target.substring(6) : target;
		try
		{
			final AdaptationTable t = pHub.table(table);
			out.put("records", Integer.valueOf(pHub.count(t, null)));
			if (t.getTableOccurrenceRootNode().getNode(Path.parse("./Stewardship/refreshedAt")) != null)
			{
				final Adaptation latest = pHub.first(t, "osd:is-not-null(./Stewardship/refreshedAt)",
					new RequestSortCriteria().add(Path.parse("./Stewardship/refreshedAt"), false));
				out.put("lastRefreshedAt", latest == null ? null : latest.get(Path.parse("./Stewardship/refreshedAt")));
			}
		}
		catch (final HubData.Refused ex)
		{
			out.put("records", null);
			out.put("note", ex.getMessage());
		}
		final String id = String.valueOf(pRow.get(Path.parse("./id")));
		out.put("refreshMode", RefreshJobs.PAGED.containsKey(id) ? "paged" : RefreshJobs.PER_KEY.containsKey(id) ? "perKey" : "single");
		return out;
	}

	// ---------------------------------------------------------------- refresh

	public Map<String, Object> refresh(final String pSourceId, final boolean pDryRun, final RefreshJobs.Credentials pCredentials, final String pBaseUrl,
		final List<String> pSeedKeys)
	{
		final RefreshJobs.Job job = RefreshJobs.start(this.hub(), pSourceId, pDryRun, pCredentials, pBaseUrl, pSeedKeys);
		RefDataService.SOURCES_CACHE.clear();
		return job.json();
	}

	public Map<String, Object> job(final String pId)
	{
		if (!Checks.matches(Checks.JOB_ID, pId))
		{
			throw new HubData.Refused(400, "Invalid job id");
		}
		final RefreshJobs.Job job = RefreshJobs.get(pId);
		if (job == null || !this.mayRead(job))
		{
			throw new HubData.Refused(404, "No job " + pId);
		}
		if (job.finished())
		{
			RefDataService.SOURCES_CACHE.clear();
		}
		return job.json();
	}

	public List<Map<String, Object>> jobs()
	{
		final List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
		for (final RefreshJobs.Job job : RefreshJobs.list())
		{
			if (this.mayRead(job))
			{
				out.add(job.json());
			}
		}
		return out;
	}

	/** A job is visible to the user who started it and to administrators. */
	private boolean mayRead(final RefreshJobs.Job pJob)
	{
		return pJob.user().equals(this.session.getUserReference().getUserId()) || this.session.isUserInRole(Profile.ADMINISTRATOR);
	}

	// ---------------------------------------------------------------- data

	public List<Map<String, Object>> tables()
	{
		return this.hub().tables();
	}

	public Map<String, Object> records(final String pTable, final String pText, final String pAfter, final Integer pLimit)
	{
		final HubData hub = this.hub();
		return hub.page(hub.table(pTable), pText, pAfter, Checks.limit(pLimit, 50));
	}

	public Map<String, Object> record(final String pTable, final String pKey)
	{
		final HubData hub = this.hub();
		return hub.record(hub.record(hub.table(pTable), pKey), true);
	}

	public Map<String, Object> lookup(final String pType, final String pCode)
	{
		return this.hub().lookup(pType, pCode);
	}

	public Map<String, Object> validate(final String pType, final String pValue)
	{
		return this.hub().validate(pType, pValue);
	}

	public Map<String, Object> hierarchy(final String pTable, final String pKey, final Integer pChildren)
	{
		return this.hub().hierarchy(pTable == null ? "Icd10Cm" : pTable, pKey, Checks.limit(pChildren, 100));
	}

	/** Where the hub's taxonomies go in the Ontology module, and which lists already have one. */
	public Map<String, Object> taxonomy(final String pDataspace, final String pDataset)
	{
		return com.on.ebx.refdata.crosswalk.TaxonomySync.status(this.repository, this.session, this.hub(), pDataspace, pDataset);
	}

	/** Publishes reference lists as taxonomies in the Ontology module (stewards; dry run by default). */
	public Map<String, Object> taxonomySync(final List<String> pDomains, final String pDataspace, final String pDataset, final boolean pDryRun)
	{
		if (!com.on.ebx.refdata.governance.Governance.isSteward(this.session))
		{
			throw new HubData.Refused(403, "Publishing taxonomies is for reference data stewards");
		}
		if (pDomains != null && pDomains.size() > 200)
		{
			throw new HubData.Refused(400, "At most 200 lists per call");
		}
		if (pDomains != null)
		{
			for (final String d : pDomains)
			{
				if (d == null || !d.matches("[A-Za-z0-9_\\-]{1,64}"))
				{
					throw new HubData.Refused(400, "Invalid domain id");
				}
			}
		}
		return com.on.ebx.refdata.crosswalk.TaxonomySync.sync(this.repository, this.session, this.hub(), this.locale, pDomains, pDataspace, pDataset, pDryRun);
	}

	/** A large classification as a compact tree, two levels at a time, or the hits of a search with their path. */
	public Map<String, Object> tree(final String pTable, final String pRoot, final Integer pDepth, final String pQuery)
	{
		if (pRoot != null && !pRoot.isEmpty() && !Checks.matches(Checks.CODE, pRoot))
		{
			throw new HubData.Refused(400, "Invalid code");
		}
		if (pQuery != null && !pQuery.isEmpty() && !Checks.matches(Checks.SEARCH, pQuery))
		{
			throw new HubData.Refused(400, "Invalid search text");
		}
		return TreeIndex.answer(this.hub(), pTable, pRoot, pDepth, pQuery, this.locale);
	}

	public Map<String, Object> convert(final String pFrom, final String pTo, final String pAmount, final String pDate)
	{
		BigDecimal amount = BigDecimal.ONE;
		if (pAmount != null && !pAmount.isEmpty())
		{
			if (!pAmount.matches("-?\\d{1,15}(\\.\\d{1,8})?"))
			{
				throw new HubData.Refused(400, "amount is a decimal number");
			}
			amount = new BigDecimal(pAmount);
		}
		return this.hub().convert(pFrom, pTo, amount, pDate);
	}

	public Map<String, Object> gs1(final String pData)
	{
		return Gs1.parse(this.hub(), pData);
	}

	// ---------------------------------------------------------------- governance

	/** Every record that uses this one (in the hub and in other data models), as the caller may see them. */
	public Map<String, Object> whereUsed(final String pTable, final String pKey)
	{
		final HubData hub = this.hub();
		return com.on.ebx.refdata.governance.WhereUsed.of(hub.record(hub.table(pTable), pKey), this.session, this.locale, 25);
	}

	/** Starts a change request (create, edit, retire, delete) and gives its first work item to the caller. */
	public Map<String, Object> requestChange(final String pAction, final String pTable, final String pKey, final String pReason, final String pUiBase)
	{
		return com.on.ebx.refdata.governance.ChangeRequests.launch(this.session, this.repository, this.locale, this.hub(), pAction, pTable, pKey, pReason,
			pUiBase);
	}

	public Map<String, Object> governance()
	{
		return com.on.ebx.refdata.governance.GovernanceSetup.status(this.repository, this.session);
	}

	public Map<String, Object> governanceExpire(final boolean pDryRun)
	{
		try
		{
			return com.on.ebx.refdata.governance.Expiry.run(this.hub().dataset(), this.session, pDryRun);
		}
		catch (final com.orchestranetworks.service.OperationException e)
		{
			throw new HubData.Refused(e.getMessage().startsWith("Only") ? 403 : 500, e.getMessage());
		}
	}

	public Map<String, Object> governanceInstall()
	{
		return com.on.ebx.refdata.governance.GovernanceSetup.install(this.repository, this.session);
	}

	// ---------------------------------------------------------------- crosswalk

	/** The Reference Data Crosswalk of this hub (404 when its model predates release 1.4). */
	public com.on.ebx.refdata.crosswalk.Crosswalk crosswalk()
	{
		return new com.on.ebx.refdata.crosswalk.Crosswalk(this.hub(), this.locale);
	}

	/** Starts a change request reviewing the pending crosswalk proposals of one application domain. */
	public Map<String, Object> requestReview(final String pDomain, final String pReason, final String pUiBase)
	{
		this.crosswalk();
		return com.on.ebx.refdata.governance.ChangeRequests.launch(this.session, this.repository, this.locale, this.hub(), "review",
			com.on.ebx.refdata.crosswalk.XwPaths.APPLICATION_VALUE, pDomain, pReason, pUiBase);
	}

	// ---------------------------------------------------------------- registration of new reference data

	/** Submits a new reference domain (Global, Hybrid or Local) for a steward's approval. */
	public Map<String, Object> registerDomain(final Map<String, Object> pBody, final String pChannel)
	{
		this.crosswalk();
		return com.on.ebx.refdata.crosswalk.Registrations.submit(this.session, this.repository, this.locale, this.hub(), pBody, pChannel, null);
	}

	public Map<String, Object> registrations(final String pStatus, final int pLimit)
	{
		this.crosswalk();
		return com.on.ebx.refdata.crosswalk.Registrations.list(this.hub(), this.repository, pStatus, pLimit, this.locale);
	}

	public Map<String, Object> registration(final String pId)
	{
		this.crosswalk();
		return com.on.ebx.refdata.crosswalk.Registrations.get(this.hub(), pId, this.locale);
	}

	/** A steward's decision (approve or reject, with a note), with the steward's own session. */
	public Map<String, Object> decideRegistration(final String pId, final String pDecision, final String pNote)
	{
		this.crosswalk();
		return com.on.ebx.refdata.crosswalk.Registrations.decide(this.session, this.repository, this.hub(), pId, pDecision, pNote, this.locale);
	}

	// ---------------------------------------------------------------- Data Catalog

	public Map<String, Object> catalogStatus()
	{
		return com.on.ebx.refdata.crosswalk.CatalogLinks.status(this.repository, this.hub());
	}

	public Map<String, Object> catalogGate(final String pTable)
	{
		this.hub().table(pTable); // 404 / 403 as for any table
		return com.on.ebx.refdata.crosswalk.CatalogLinks.gate(this.repository, this.hub(), pTable);
	}

	public Map<String, Object> catalogSync(final boolean pDryRun, final String pBaseUrl)
	{
		this.crosswalk();
		return com.on.ebx.refdata.crosswalk.CatalogLinks.sync(this.repository, this.session, this.hub(), pDryRun, pBaseUrl);
	}

	// ---------------------------------------------------------------- usage statistics

	/** Calls to the hub over the last days, grouped by consumer, application, channel, operation, target or day. */
	public Map<String, Object> usage(final int pDays, final String pBy, final int pTop)
	{
		return Usage.summary(this.repository, this.session, this.hub().dataset(), pDays, pBy, pTop);
	}

	/**
	 * Installs the Insight dashboard "Reference Data Hub usage" (administrators), then computes its indicators once with
	 * the caller's session.
	 */
	public Map<String, Object> insightInstall()
	{
		if (!this.session.isUserInRole(com.orchestranetworks.service.Profile.ADMINISTRATOR))
		{
			throw new HubData.Refused(403, "Installing the Insight usage dashboard is for administrators");
		}
		if (!com.on.ebx.refdata.insight.Insight.present())
		{
			throw new HubData.Refused(409, "The Insight add-on (ebx-addon-dpra) is not installed on this server");
		}
		final Map<String, Object> out;
		try
		{
			out = com.on.ebx.refdata.insight.UsageDashboard.install(this.repository, this.session, com.on.ebx.refdata.RefDataPaths.USAGE_DATASPACE,
				com.on.ebx.refdata.RefDataPaths.USAGE_DATASET, System.getProperty("ebx.refdata.stewardRole", "ReferenceDataSteward").trim());
		}
		catch (final IllegalStateException ex)
		{
			throw new HubData.Refused(409, ex.getMessage());
		}
		out.putAll(com.on.ebx.refdata.insight.Insight.run(this.session, com.on.ebx.refdata.insight.UsageDashboard.indicatorIds()));
		return out;
	}

	/** Runs Insight indicators now (after Setup installs the usage dashboard); administrators and stewards. */
	public Map<String, Object> insightRun(final java.util.List<String> pIndicatorIds)
	{
		if (!com.on.ebx.refdata.governance.Governance.isSteward(this.session))
		{
			throw new HubData.Refused(403, "Running Insight indicators is for reference data stewards and administrators");
		}
		if (pIndicatorIds == null || pIndicatorIds.isEmpty() || pIndicatorIds.size() > 20)
		{
			throw new HubData.Refused(400, "indicators: 1 to 20 indicator ids");
		}
		for (final String id : pIndicatorIds)
		{
			if (id == null || !id.matches("[A-Za-z0-9-]{1,64}"))
			{
				throw new HubData.Refused(400, "indicators: ids are letters, digits and hyphens");
			}
		}
		return com.on.ebx.refdata.insight.Insight.run(this.session, pIndicatorIds);
	}
}
