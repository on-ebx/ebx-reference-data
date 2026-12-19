package com.on.ebx.refdata.crosswalk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.on.ebx.refdata.RefDataPaths;
import com.on.ebx.refdata.core.HubData;
import com.on.ebx.refdata.governance.Governance;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * The hub in the Data Catalog (module ebx-data-catalog, optional): every reference table of the hub becomes a catalog
 * asset of source {@code EBX_REFHUB} in business domain {@code REFERENCE}, and every reference domain of the crosswalk a
 * business glossary term ({@code RD_<domain>}, status Approved: its stewards approved it), linked back from the domain's
 * Glossary term field. Run by a steward ({@link #sync}) or by the registration workflow for the domain it just created
 * ({@link #linkDomain}); does nothing when the catalog is not installed.
 * <p>
 * Only the fields the hub knows are written: names, description, row count, status. Owner, steward, tags, trust,
 * certification and quality stay the catalog's. JVM properties: {@code ebx.refdata.catalog.dataspace} and
 * {@code .dataset} (default DataCatalog), {@code .source} (EBX_REFHUB), {@code .domain} (REFERENCE).
 */
public final class CatalogLinks
{
	static final String TERM_PREFIX = "RD_";
	static final Set<String> NOT_ASSETS = new LinkedHashSet<String>(Arrays.asList("ReferenceSource", "XwCategory", "XwDomain", "XwValueLabel",
		"XwAttribute", "XwAttributeValue", "XwApplicationValue", "XwRegistration"));

	private CatalogLinks()
	{
	}

	static String setting(final String pName, final String pDefault)
	{
		final String v = System.getProperty("ebx.refdata.catalog." + pName);
		return v == null || v.trim().isEmpty() ? pDefault : v.trim();
	}

	/** The catalog dataset, or null when the Data Catalog is not installed on this server. */
	static Adaptation catalog(final Repository pRepository)
	{
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(CatalogLinks.setting("dataspace", "DataCatalog")));
		final Adaptation ds = home == null || !home.isOpen() ? null : home.findAdaptationOrNull(AdaptationName.forName(CatalogLinks.setting("dataset", "DataCatalog")));
		return ds == null || ds.getSchemaNode().getNode(Path.parse("/root/GlossaryTerm")) == null || ds.getSchemaNode().getNode(Path.parse("/root/Asset")) == null
			? null
			: ds;
	}

	public static String termCode(final String pDomain)
	{
		final String code = CatalogLinks.TERM_PREFIX + pDomain.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
		return code.length() > 60 ? code.substring(0, 60) : code;
	}

	static String assetKey(final String pSource, final Adaptation pHub, final String pTable)
	{
		return pSource + ":" + CatalogLinks.qualified(pHub, pTable);
	}

	static String qualified(final Adaptation pHub, final String pTable)
	{
		return pHub.getHome().getKey().getName() + "/" + pHub.getAdaptationName().getStringName() + "/root/" + pTable;
	}

	// ------------------------------------------------------------------ status

	public static Map<String, Object> status(final Repository pRepository, final HubData pHub)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		final Adaptation catalog = CatalogLinks.catalog(pRepository);
		out.put("catalogInstalled", Boolean.valueOf(catalog != null));
		if (catalog == null)
		{
			out.put("note", "The Data Catalog (ebx-data-catalog) is not installed on this server: the hub works without it");
			return out;
		}
		final String source = CatalogLinks.setting("source", "EBX_REFHUB");
		out.put("source", source);
		out.put("assets", Integer.valueOf(CatalogLinks.count(catalog, "/root/Asset", "./source='" + source + "'")));
		out.put("terms", Integer.valueOf(CatalogLinks.count(catalog, "/root/GlossaryTerm", "starts-with(./code,'" + CatalogLinks.TERM_PREFIX + "')")));
		final List<String> unlinked = new ArrayList<String>();
		for (final Adaptation d : CatalogLinks.referenceDomains(pHub.dataset()))
		{
			if (d.getString(XwPaths.GLOSSARY_TERM) == null)
			{
				unlinked.add(d.getString(XwPaths.ID));
			}
		}
		out.put("domainsWithoutTerm", unlinked);
		return out;
	}

	static int count(final Adaptation pDataset, final String pTable, final String pFilter)
	{
		final Request r = pDataset.getTable(Path.parse(pTable)).createRequest();
		r.setXPathFilter(pFilter);
		final RequestResult res = r.execute();
		try
		{
			return res.getSize();
		}
		finally
		{
			res.close();
		}
	}

	/** The reference domains of a hub that are not retired (usage statistics, catalog). */
	public static List<Adaptation> referenceDomainsOf(final Adaptation pHub)
	{
		return CatalogLinks.referenceDomains(pHub);
	}

	static List<Adaptation> referenceDomains(final Adaptation pHub)
	{
		final List<Adaptation> out = new ArrayList<Adaptation>();
		if (pHub.getSchemaNode().getNode(XwPaths.table(XwPaths.DOMAIN)) == null)
		{
			return out;
		}
		final Request r = pHub.getTable(XwPaths.table(XwPaths.DOMAIN)).createRequest();
		r.setXPathFilter("./kind='Reference' and (osd:is-null(./lifecycle/status) or ./lifecycle/status!='Retired')");
		final RequestResult res = r.execute();
		try
		{
			for (Adaptation a = res.nextAdaptation(); a != null; a = res.nextAdaptation())
			{
				out.add(a);
			}
		}
		finally
		{
			res.close();
		}
		return out;
	}

	// ------------------------------------------------------------------ sync

	/**
	 * Publishes the hub to the catalog (stewards and administrators): the source, one asset per reference table, one
	 * approved glossary term per reference domain, and the link from each domain to its term.
	 *
	 * @param pBaseUrl e.g. http://host:8100, for the assets' links; null leaves them relative
	 */
	public static Map<String, Object> sync(final Repository pRepository, final Session pSession, final HubData pHub, final boolean pDryRun,
		final String pBaseUrl)
	{
		if (!Governance.isSteward(pSession))
		{
			throw new HubData.Refused(403, "Only a reference data steward or an administrator publishes the hub to the catalog");
		}
		final Adaptation catalog = CatalogLinks.catalog(pRepository);
		if (catalog == null)
		{
			throw new HubData.Refused(404, "The Data Catalog (ebx-data-catalog) is not installed on this server");
		}
		final Adaptation hub = pHub.dataset();
		final String source = CatalogLinks.setting("source", "EBX_REFHUB");
		final List<SchemaNode> tables = new ArrayList<SchemaNode>();
		for (final SchemaNode n : hub.getSchemaNode().getNode(Path.parse("/root")).getNodeChildren())
		{
			final String name = n.getPathInSchema().getLastStep().format();
			if (n.isTableNode() && !RefDataPaths.CONFIG_TABLES.contains(name) && !CatalogLinks.NOT_ASSETS.contains(name))
			{
				tables.add(n);
			}
		}
		final List<Adaptation> domains = CatalogLinks.referenceDomains(hub);
		final Map<String, Long> popularity = CatalogLinks.popularity(pRepository, domains);
		final int[] counts = new int[10]; // assets created, updated, terms created, updated, columns, rules created, rules kept, dictionaries created, updated, too long
		if (!pDryRun)
		{
			CatalogLinks.write(pSession, catalog, pContext -> {
				CatalogLinks.source(pContext, catalog, source, hub);
				for (final SchemaNode t : tables)
				{
					counts[CatalogLinks.asset(pContext, catalog, source, hub, t, pBaseUrl, popularity) ? 0 : 1]++;
					final String key = CatalogLinks.assetKey(source, hub, t.getPathInSchema().getLastStep().format());
					counts[4] += CatalogLinks.columns(pContext, catalog, key, t);
					for (final String[] rule : CatalogLinks.rules(t))
					{
						counts[CatalogLinks.rule(pContext, catalog, key, rule) ? 5 : 6]++;
					}
				}
				for (final Adaptation d : domains)
				{
					counts[CatalogLinks.term(pContext, catalog, d) ? 2 : 3]++;
				}
				for (final Adaptation d : domains)
				{
					counts[7 + CatalogLinks.dictionary(pContext, catalog, hub, d)]++;
				}
			});
			CatalogLinks.linkBack(pSession, hub, domains);
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("dryRun", Boolean.valueOf(pDryRun));
		out.put("source", source);
		out.put("tables", Integer.valueOf(tables.size()));
		out.put("domains", Integer.valueOf(domains.size()));
		if (!pDryRun)
		{
			out.put("assetsCreated", Integer.valueOf(counts[0]));
			out.put("assetsUpdated", Integer.valueOf(counts[1]));
			out.put("termsCreated", Integer.valueOf(counts[2]));
			out.put("termsUpdated", Integer.valueOf(counts[3]));
			out.put("columns", Integer.valueOf(counts[4]));
			out.put("qualityRulesCreated", Integer.valueOf(counts[5]));
			out.put("qualityRulesKept", Integer.valueOf(counts[6]));
			out.put("dictionariesCreated", Integer.valueOf(counts[7]));
			out.put("dictionariesUpdated", Integer.valueOf(counts[8]));
			out.put("dictionariesTooLong", Integer.valueOf(counts[9]));
			out.put("next", "The catalog runs the quality rules on its schedule (or Run quality rules in the catalog); the gate of each asset ("
				+ CatalogLinks.setting("gateMode", "WARN") + ", minimum score " + CatalogLinks.setting("gateMinScore", "95")
				+ ") is then answered by GET /ebx-data-catalog/rest/v1/gate?asset=<asset key> and by GET /ebx-reference-data/rest/v1/catalog/gate/<table>");
		}
		return out;
	}

	/**
	 * The reference domain as a data quality dictionary of the catalog: a rule template "&lt;domain&gt; codes are in the
	 * reference list" (allowed values: the active codes), applied automatically to every column of every catalog asset that
	 * carries the domain's glossary term, in EBX or in any other system the catalog scans. A template that exists keeps
	 * the catalog's settings; only its list of codes follows the domain. 0: created, 1: updated, 2: list too long for a
	 * template (2,000 characters): the domain's own quality rules and the crosswalk cover it.
	 */
	static int dictionary(final ProcedureContext pContext, final Adaptation pCatalog, final Adaptation pHub, final Adaptation pDomain) throws Exception
	{
		final AdaptationTable t = pCatalog.getTable(Path.parse("/root/DQRuleTemplate"));
		if (t == null || pCatalog.getSchemaNode().getNode(Path.parse("/root/DQRuleTemplate/expression")) == null)
		{
			return 2;
		}
		final String id = pDomain.getString(XwPaths.ID);
		final List<String> codes = new ArrayList<String>();
		final Request r = pHub.getTable(XwPaths.table(XwPaths.REFERENCE_VALUE)).createRequest();
		r.setXPathFilter("./domain='" + id + "' and (osd:is-null(./lifecycle/status) or ./lifecycle/status!='Retired')");
		final RequestResult res = r.execute();
		try
		{
			for (Adaptation a = res.nextAdaptation(); a != null; a = res.nextAdaptation())
			{
				final String code = a.getString(XwPaths.CODE);
				if (code != null && !code.contains("|"))
				{
					codes.add(code);
				}
			}
		}
		finally
		{
			res.close();
		}
		final String expression = String.join("|", codes);
		if (codes.isEmpty() || expression.length() > 2000)
		{
			return 2;
		}
		final String code = CatalogLinks.cut(CatalogLinks.termCode(id) + "_IN_LIST", 80);
		final Adaptation existing = t.lookupAdaptationByPrimaryKey(t.computePrimaryKey(new Object[] { code }));
		final ValueContextForUpdate v = existing == null ? pContext.getContextForNewOccurrence(t) : pContext.getContext(existing.getAdaptationName());
		v.setValue(expression, Path.parse("./expression"));
		if (existing != null)
		{
			pContext.doModifyContent(existing, v);
			return 1;
		}
		v.setValue(code, Path.parse("./code"));
		v.setValue(CatalogLinks.cut(pDomain.getString(XwPaths.LABEL) + ": the code is one of the reference list " + id, 200), Path.parse("./name"));
		v.setValue(CatalogLinks.cut("Reference data dictionary from the Reference Data Hub: the active codes of crosswalk domain " + id
			+ ", kept in step by Publish to the Data Catalog. Applied to every column carrying the glossary term " + CatalogLinks.termCode(id) + ".", 4000),
			Path.parse("./description"));
		final AdaptationTable dims = pCatalog.getTable(Path.parse("/root/DQDimension"));
		v.setValue(dims.lookupAdaptationByPrimaryKey(dims.computePrimaryKey(new Object[] { "VALIDITY" })) != null ? "VALIDITY" : "CONFORMITY", Path.parse("./dimension"));
		v.setValue("ENUM_WHITELIST", Path.parse("./ruleType"));
		final AdaptationTable terms = pCatalog.getTable(Path.parse("/root/GlossaryTerm"));
		if (terms.lookupAdaptationByPrimaryKey(terms.computePrimaryKey(new Object[] { CatalogLinks.termCode(id) })) != null)
		{
			v.setValue(java.util.Collections.singletonList(CatalogLinks.termCode(id)), Path.parse("./glossaryTerms"));
			v.setValue(Boolean.TRUE, Path.parse("./automation"));
		}
		v.setValue("MEDIUM", Path.parse("./criticality"));
		v.setValue(Integer.valueOf(100), Path.parse("./target"));
		v.setValue(Integer.valueOf(95), Path.parse("./acceptable"));
		v.setValue("DAILY", Path.parse("./frequency"));
		v.setValue("EBX_EXACT", Path.parse("./method"));
		v.setValue("APPROVED", Path.parse("./status"));
		pContext.doCreateOccurrence(v, t);
		return 0;
	}

	/** The glossary term of one new domain (the registration workflow, after a steward approved it). Null: no catalog. */
	static String linkDomain(final Repository pRepository, final Session pSession, final Adaptation pHub, final String pDomain)
	{
		final Adaptation catalog = CatalogLinks.catalog(pRepository);
		final Adaptation d = XwPaths.domain(pHub, pDomain);
		if (catalog == null || d == null)
		{
			return null;
		}
		try
		{
			CatalogLinks.write(pSession, catalog, pContext -> CatalogLinks.term(pContext, catalog, d));
			CatalogLinks.linkBack(pSession, pHub, java.util.Collections.singletonList(d));
			return "glossary term " + CatalogLinks.termCode(pDomain);
		}
		catch (final RuntimeException ex)
		{
			return "no glossary term (" + ex.getMessage() + ")";
		}
	}

	interface Work
	{
		void run(ProcedureContext pContext) throws Exception;
	}

	static void write(final Session pSession, final Adaptation pDataset, final Work pWork)
	{
		final ProcedureResult done = ProgrammaticService.createForSession(pSession, pDataset.getHome()).execute(pContext -> {
			pContext.setAllPrivileges(true);
			pWork.run(pContext);
		});
		if (done.hasFailed())
		{
			throw new HubData.Refused(409, "The catalog refused the change: " + done.getExceptionFullMessage(Locale.ENGLISH));
		}
	}

	static void source(final ProcedureContext pContext, final Adaptation pCatalog, final String pId, final Adaptation pHub) throws Exception
	{
		final AdaptationTable t = pCatalog.getTable(Path.parse("/root/Source"));
		if (t.lookupAdaptationByPrimaryKey(t.computePrimaryKey(new Object[] { pId })) != null)
		{
			return;
		}
		final ValueContextForUpdate v = pContext.getContextForNewOccurrence(t);
		v.setValue(pId, Path.parse("./id"));
		v.setValue("EBX Reference Data Hub", Path.parse("./label"));
		v.setValue("The governed reference data of this EBX server (dataspace " + pHub.getHome().getKey().getName() + ", dataset "
			+ pHub.getAdaptationName().getStringName() + "): public and industry code lists and the crosswalk. Published by the module ebx-reference-data.",
			Path.parse("./description"));
		v.setValue("EBX", Path.parse("./platform"));
		v.setValue("PROD", Path.parse("./environment"));
		pContext.doCreateOccurrence(v, t);
	}

	/** True when created. */
	/**
	 * Calls of the last 30 days per hub table, from the usage statistics: a call about a hub table counts for it, a call
	 * about a reference domain counts for the hub table behind the domain, or for the crosswalk values when none.
	 */
	static Map<String, Long> popularity(final Repository pRepository, final List<Adaptation> pDomains)
	{
		final Map<String, Long> out = new java.util.HashMap<String, Long>();
		final Map<String, String> tableOf = new java.util.HashMap<String, String>();
		for (final Adaptation d : pDomains)
		{
			final String table = d.getString(XwPaths.HUB_TABLE);
			tableOf.put(d.getString(XwPaths.ID), table == null || table.isEmpty() ? XwPaths.REFERENCE_VALUE : table);
		}
		for (final Map.Entry<String, Long> e : com.on.ebx.refdata.core.Usage.callsByTarget30d(pRepository).entrySet())
		{
			final String table = tableOf.containsKey(e.getKey()) ? tableOf.get(e.getKey()) : e.getKey();
			final Long previous = out.get(table);
			out.put(table, Long.valueOf((previous == null ? 0L : previous.longValue()) + e.getValue().longValue()));
		}
		return out;
	}

	static boolean asset(final ProcedureContext pContext, final Adaptation pCatalog, final String pSource, final Adaptation pHub, final SchemaNode pTable,
		final String pBaseUrl, final Map<String, Long> pPopularity) throws Exception
	{
		final String name = pTable.getPathInSchema().getLastStep().format();
		final String key = CatalogLinks.assetKey(pSource, pHub, name);
		final AdaptationTable t = pCatalog.getTable(Path.parse("/root/Asset"));
		final Adaptation existing = t.lookupAdaptationByPrimaryKey(t.computePrimaryKey(new Object[] { key }));
		final ValueContextForUpdate v = existing == null ? pContext.getContextForNewOccurrence(t) : pContext.getContext(existing.getAdaptationName());
		final RequestResult all = pHub.getTable(pTable.getPathInSchema()).createRequest().execute();
		final int rows;
		try
		{
			rows = all.getSize();
		}
		finally
		{
			all.close();
		}
		if (existing == null)
		{
			v.setValue(key, Path.parse("./assetKey"));
			v.setValue(pSource, Path.parse("./source"));
			v.setValue("TABLE", Path.parse("./kind"));
			v.setValue(pHub.getHome().getKey().getName() + "/" + pHub.getAdaptationName().getStringName(), Path.parse("./schemaName"));
			v.setValue("/root/" + name, Path.parse("./physicalName"));
			v.setValue(CatalogLinks.qualified(pHub, name), Path.parse("./qualifiedName"));
			final AdaptationTable doms = pCatalog.getTable(Path.parse("/root/Domain"));
			final String domain = CatalogLinks.setting("domain", "REFERENCE");
			if (doms.lookupAdaptationByPrimaryKey(doms.computePrimaryKey(new Object[] { domain })) != null)
			{
				v.setValue(domain, Path.parse("./domain"));
			}
			v.setValue("PUBLIC", Path.parse("./sensitivity"));
			final String mode = CatalogLinks.setting("gateMode", "WARN");
			if (Arrays.asList("OFF", "WARN", "BLOCK").contains(mode))
			{
				v.setValue(mode, Path.parse("./gateMode"));
			}
			try
			{
				v.setValue(new java.math.BigDecimal(CatalogLinks.setting("gateMinScore", "95")), Path.parse("./gateMinScore"));
			}
			catch (final NumberFormatException ex)
			{
				// no minimum score: the gate still answers on failing critical rules
			}
			if ("ExchangeRate".equals(name))
			{
				v.setValue(java.math.BigDecimal.valueOf(72), Path.parse("./obsExpectedRefreshHours")); // daily ECB rates, a long weekend allowed
			}
		}
		v.setValue(CatalogLinks.cut(pTable.getLabel(Locale.ENGLISH), 200), Path.parse("./businessName"));
		final String description = pTable.getDescription(Locale.ENGLISH);
		if (description != null)
		{
			v.setValue(CatalogLinks.cut(description, 4000), Path.parse("./description"));
		}
		v.setValue(java.math.BigDecimal.valueOf(rows), Path.parse("./rowCount"));
		if (pCatalog.getSchemaNode().getNode(Path.parse("/root/Asset/queryCount30d")) != null)
		{
			final Long calls = pPopularity == null ? null : pPopularity.get(name);
			v.setValue(java.math.BigDecimal.valueOf(calls == null ? 0L : calls.longValue()), Path.parse("./queryCount30d"));
		}
		v.setValue("ACTIVE", Path.parse("./status"));
		v.setValue((pBaseUrl == null ? "" : pBaseUrl) + "/ebx-dataservices/rest/data/v1/B" + pHub.getHome().getKey().getName() + "/"
			+ pHub.getAdaptationName().getStringName() + "/root/" + name, Path.parse("./url"));
		v.setValue(new Date(), Path.parse("./lastSeen"));
		if (existing == null)
		{
			v.setValue(new Date(), Path.parse("./firstSeen"));
			pContext.doCreateOccurrence(v, t);
			return true;
		}
		pContext.doModifyContent(existing, v);
		return false;
	}

	/** True when created. The definition says what the list is, its scope and who publishes it. */
	static boolean term(final ProcedureContext pContext, final Adaptation pCatalog, final Adaptation pDomain) throws Exception
	{
		final String id = pDomain.getString(XwPaths.ID);
		final String code = CatalogLinks.termCode(id);
		final AdaptationTable t = pCatalog.getTable(Path.parse("/root/GlossaryTerm"));
		final Adaptation existing = t.lookupAdaptationByPrimaryKey(t.computePrimaryKey(new Object[] { code }));
		final ValueContextForUpdate v = existing == null ? pContext.getContextForNewOccurrence(t) : pContext.getContext(existing.getAdaptationName());
		final String scope = CatalogLinks.scope(pDomain);
		final StringBuilder def = new StringBuilder();
		if (pDomain.getString(XwPaths.DESCRIPTION) != null)
		{
			def.append(pDomain.getString(XwPaths.DESCRIPTION).trim()).append(' ');
		}
		def.append("Reference data, scope ").append(scope).append(" (")
			.append("Global".equals(scope) ? "the publisher's list, never typed in" : "Hybrid".equals(scope) ? "a global list plus local values" : "maintained by its stewards")
			.append(").");
		if (pDomain.getString(XwPaths.STANDARD) != null)
		{
			def.append(" Standard: ").append(pDomain.getString(XwPaths.STANDARD)).append('.');
		}
		if (pDomain.getString(XwPaths.PUBLISHER) != null)
		{
			def.append(" Published by ").append(pDomain.getString(XwPaths.PUBLISHER)).append('.');
		}
		def.append(" Governed in the EBX Reference Data Hub, crosswalk domain ").append(id).append('.');
		if (existing == null)
		{
			v.setValue(code, Path.parse("./code"));
			final AdaptationTable doms = pCatalog.getTable(Path.parse("/root/Domain"));
			final String domain = CatalogLinks.setting("domain", "REFERENCE");
			if (doms.lookupAdaptationByPrimaryKey(doms.computePrimaryKey(new Object[] { domain })) != null)
			{
				v.setValue(domain, Path.parse("./domain"));
			}
		}
		v.setValue(CatalogLinks.cut(pDomain.getString(XwPaths.LABEL), 120), Path.parse("./label"));
		v.setValue(CatalogLinks.cut(def.toString(), 4000), Path.parse("./definition"));
		final List<String> synonyms = new ArrayList<String>();
		synonyms.add(CatalogLinks.cut(id, 120));
		if (pDomain.getString(XwPaths.STANDARD) != null)
		{
			synonyms.add(CatalogLinks.cut(pDomain.getString(XwPaths.STANDARD), 120));
		}
		v.setValue(synonyms, Path.parse("./synonyms"));
		v.setValue("APPROVED", Path.parse("./status"));
		if (existing == null)
		{
			pContext.doCreateOccurrence(v, t);
			return true;
		}
		pContext.doModifyContent(existing, v);
		return false;
	}

	static String scope(final Adaptation pDomain)
	{
		return CrosswalkTrigger.effectiveScope(pDomain);
	}

	/** Sets the Glossary term field of the domains, as the module (a steward ran the sync or approved the registration). */
	static void linkBack(final Session pSession, final Adaptation pHub, final List<Adaptation> pDomains)
	{
		final List<Adaptation> todo = new ArrayList<Adaptation>();
		for (final Adaptation d : pDomains)
		{
			if (!CatalogLinks.termCode(d.getString(XwPaths.ID)).equals(d.getString(XwPaths.GLOSSARY_TERM)))
			{
				todo.add(d);
			}
		}
		if (todo.isEmpty())
		{
			return;
		}
		final ProcedureResult[] done = new ProcedureResult[1];
		Governance.asModule(() -> done[0] = ProgrammaticService.createForSession(pSession, pHub.getHome()).execute(pContext -> {
			pContext.setAllPrivileges(true);
			for (final Adaptation d : todo)
			{
				final Adaptation now = XwPaths.domain(pHub, d.getString(XwPaths.ID));
				final ValueContextForUpdate v = pContext.getContext(now.getAdaptationName());
				v.setValue(CatalogLinks.termCode(d.getString(XwPaths.ID)), XwPaths.GLOSSARY_TERM);
				pContext.doModifyContent(now, v);
			}
		}));
		if (done[0].hasFailed())
		{
			throw new HubData.Refused(409, "Linking the domains to their terms failed: " + done[0].getExceptionFullMessage(Locale.ENGLISH));
		}
	}

	// ------------------------------------------------------------------ columns, quality rules, gate

	/** Code formats of the standards the hub carries: table → field → regular expression (the whole value). */
	static final String[][] FORMATS = { { "Country", "alpha2", "[A-Z]{2}", "ISO 3166-1 alpha-2" }, { "Country", "alpha3", "[A-Z]{3}", "ISO 3166-1 alpha-3" },
		{ "Country", "numericCode", "[0-9]{3}", "ISO 3166-1 numeric" }, { "Subdivision", "code", "[A-Z]{2}-[A-Z0-9]{1,3}", "ISO 3166-2" },
		{ "Currency", "code", "[A-Z]{3}", "ISO 4217" }, { "Language", "code", "[a-z]{2}", "ISO 639-1" }, { "LegalForm", "code", "[A-Z0-9]{4}", "ISO 20275 ELF" },
		{ "RegistrationAuthority", "code", "RA[0-9]{6}", "GLEIF RA list" }, { "Icd10Cm", "code", "[A-Z][0-9][0-9A-Z](\\.?[0-9A-Z]{1,4})?", "ICD-10-CM" },
		{ "Gs1ApplicationIdentifier", "ai", "[0-9]{2,4}", "GS1 AI" }, { "Gs1Prefix", "rangeStart", "[0-9]{3,12}", "GS1 prefix" },
		{ "UcumUnit", "code", "[^\\s]{1,64}", "UCUM" }, { "MarketIdentifier", "mic", "[A-Z0-9]{4}", "ISO 10383 MIC" },
		{ "MarketIdentifier", "lei", "[0-9A-Z]{18}[0-9]{2}", "LEI" }, { "CfiCode", "code", "[A-Z]{1,2}|[A-Z]{6}", "ISO 10962 CFI" } };

	/** The rules of one hub table: {column, name, dimension, ruleType, expression, criticality, target, acceptable}. */
	static List<String[]> rules(final SchemaNode pTable)
	{
		final String table = pTable.getPathInSchema().getLastStep().format();
		final SchemaNode root = pTable.getTableOccurrenceRootNode();
		final List<String[]> out = new ArrayList<String[]>();
		for (final String[] f : CatalogLinks.FORMATS)
		{
			if (f[0].equals(table) && root.getNode(Path.parse("./" + f[1])) != null)
			{
				out.add(new String[] { f[1], "A " + f[1] + " is a valid " + f[3] + " code", "CONFORMITY", "FORMAT_REGEX", f[2], "HIGH", "100", "99" });
				if (!CatalogLinks.isKey(pTable, f[1]))
				{
					out.add(new String[] { f[1], "Every record has its " + f[3] + " code", "COMPLETENESS", "NOT_NULL", null, "MEDIUM", "100", "95" });
				}
			}
		}
		if (root.getNode(Path.parse("./lifecycle/status")) != null)
		{
			out.add(new String[] { "lifecycle/status", "A retired code says when it stopped (valid to)", "VALIDITY", "XPATH_PREDICATE",
				"./lifecycle/status != 'Retired' or osd:is-not-null(./lifecycle/validTo)", "MEDIUM", "100", "98" });
			out.add(new String[] { "lifecycle/status", "A retired code names what replaces it, when something does", "VALIDITY", "XPATH_PREDICATE",
				"./lifecycle/status != 'Retired' or osd:is-not-null(./lifecycle/replacedBy) or osd:is-not-null(./lifecycle/changeNote)", "LOW", "95", "80" });
		}
		if (XwPaths.REFERENCE_VALUE.equals(table))
		{
			out.add(new String[] { "label", "Every reference value has a label", "COMPLETENESS", "NOT_NULL", null, "HIGH", "100", "99" });
			out.add(new String[] { "origin", "A value of a hub-backed domain comes from the hub record it names", "CONSISTENCY", "XPATH_PREDICATE",
				"./origin != 'Global' or osd:is-not-null(./hubKey)", "HIGH", "100", "99" });
		}
		return out;
	}

	static boolean isKey(final SchemaNode pTable, final String pField)
	{
		for (final Path k : CatalogLinks.keys(pTable))
		{
			if (k.format().equals("./" + pField))
			{
				return true;
			}
		}
		return false;
	}

	static Path[] keys(final SchemaNode pTable)
	{
		final SchemaNode[] nodes = pTable.getTableOccurrenceRootNode().getTableNode().getTablePrimaryKeyNodes();
		final Path[] out = new Path[nodes.length];
		for (int i = 0; i < nodes.length; i++)
		{
			out[i] = Path.SELF.add(nodes[i].getPathInAdaptation().format().replaceFirst("^/", ""));
		}
		return out;
	}

	/** One catalog column per terminal field of the table (groups flattened as group/field); the catalog keeps its profiling. */
	static int columns(final ProcedureContext pContext, final Adaptation pCatalog, final String pAssetKey, final SchemaNode pTable) throws Exception
	{
		final AdaptationTable t = pCatalog.getTable(Path.parse("/root/Column"));
		final List<SchemaNode> leaves = new ArrayList<SchemaNode>();
		CatalogLinks.leaves(pTable.getTableOccurrenceRootNode(), leaves);
		final Set<String> keys = new LinkedHashSet<String>();
		for (final SchemaNode k : pTable.getTableOccurrenceRootNode().getTableNode().getTablePrimaryKeyNodes())
		{
			keys.add(k.getPathInAdaptation().format().replaceFirst("^/", ""));
		}
		int position = 0;
		for (final SchemaNode n : leaves)
		{
			final String name = n.getPathInAdaptation().format().replaceFirst("^/", "");
			final String key = pAssetKey + "." + name;
			final Adaptation existing = t.lookupAdaptationByPrimaryKey(t.computePrimaryKey(new Object[] { key }));
			final ValueContextForUpdate v = existing == null ? pContext.getContextForNewOccurrence(t) : pContext.getContext(existing.getAdaptationName());
			if (existing == null)
			{
				v.setValue(key, Path.parse("./columnKey"));
				v.setValue(pAssetKey, Path.parse("./asset"));
				v.setValue(name, Path.parse("./name"));
				v.setValue(new Date(), Path.parse("./firstSeen"));
			}
			v.setValue(Integer.valueOf(++position), Path.parse("./position"));
			v.setValue(CatalogLinks.dataType(n), Path.parse("./dataType"));
			v.setValue(CatalogLinks.cut((n.getFacetOnTableReference() != null ? "foreignKey -> " + n.getFacetOnTableReference().getTablePath().format() : n.getXsTypeName() == null ? "string" : n.getXsTypeName().getNameWithoutPrefix()), 255),
				Path.parse("./nativeType"));
			v.setValue(Boolean.valueOf(n.getMinOccurs() == 0), Path.parse("./nullable"));
			v.setValue(Boolean.valueOf(keys.contains(name)), Path.parse("./primaryKey"));
			v.setValue(CatalogLinks.cut(n.getLabel(Locale.ENGLISH), 255), Path.parse("./businessName"));
			if (n.getDescription(Locale.ENGLISH) != null)
			{
				v.setValue(CatalogLinks.cut(n.getDescription(Locale.ENGLISH), 4000), Path.parse("./description"));
			}
			v.setValue("ACTIVE", Path.parse("./status"));
			v.setValue(new Date(), Path.parse("./lastSeen"));
			if (existing == null)
			{
				pContext.doCreateOccurrence(v, t);
			}
			else
			{
				pContext.doModifyContent(existing, v);
			}
		}
		return leaves.size();
	}

	static void leaves(final SchemaNode pNode, final List<SchemaNode> pOut)
	{
		for (final SchemaNode c : pNode.getNodeChildren())
		{
			if (c.isAssociationNode() || c.isSelectNode())
			{
				continue;
			}
			if (c.isTerminalValue())
			{
				pOut.add(c);
			}
			else if (c.getMaxOccurs() == 1)
			{
				CatalogLinks.leaves(c, pOut);
			}
		}
	}

	static String dataType(final SchemaNode pNode)
	{
		final String t = pNode.getXsTypeName() == null ? "string" : pNode.getXsTypeName().getNameWithoutPrefix();
		switch (t)
		{
		case "int":
		case "integer":
		case "long":
			return "INTEGER";
		case "decimal":
			return "DECIMAL";
		case "date":
			return "DATE";
		case "dateTime":
			return "TIMESTAMP";
		case "boolean":
			return "BOOLEAN";
		default:
			return pNode.getMaxOccurs() > 1 ? "ARRAY" : "STRING";
		}
	}

	/** Creates the rule when the asset has none of that name; a rule that exists keeps the catalog's settings and scores. True when created. */
	static boolean rule(final ProcedureContext pContext, final Adaptation pCatalog, final String pAssetKey, final String[] pRule) throws Exception
	{
		final AdaptationTable t = pCatalog.getTable(Path.parse("/root/DQRuleOccurrence"));
		final Request r = t.createRequest();
		r.setXPathFilter("./asset='" + pAssetKey.replace("'", "''") + "' and ./name='" + pRule[1].replace("'", "''") + "'");
		final RequestResult res = r.execute();
		try
		{
			if (res.nextAdaptation() != null)
			{
				return false;
			}
		}
		finally
		{
			res.close();
		}
		final AdaptationTable dims = pCatalog.getTable(Path.parse("/root/DQDimension"));
		final String dimension = dims.lookupAdaptationByPrimaryKey(dims.computePrimaryKey(new Object[] { pRule[2] })) != null ? pRule[2] : "VALIDITY";
		final ValueContextForUpdate v = pContext.getContextForNewOccurrence(t);
		v.setValue(pRule[1], Path.parse("./name"));
		v.setValue(pAssetKey + "." + pRule[0], Path.parse("./column"));
		v.setValue(pAssetKey, Path.parse("./asset"));
		v.setValue(dimension, Path.parse("./dimension"));
		v.setValue(pRule[3], Path.parse("./ruleType"));
		v.setValue(pRule[4], Path.parse("./expression"));
		v.setValue(pRule[5], Path.parse("./criticality"));
		v.setValue(Integer.valueOf(pRule[6]), Path.parse("./target"));
		v.setValue(Integer.valueOf(pRule[7]), Path.parse("./acceptable"));
		v.setValue("DAILY", Path.parse("./frequency"));
		v.setValue("EBX_EXACT", Path.parse("./method"));
		v.setValue("IMPORT", Path.parse("./origin"));
		v.setValue(Boolean.TRUE, Path.parse("./enabled"));
		pContext.doCreateOccurrence(v, t);
		return true;
	}

	/**
	 * The catalog's pipeline gate for one hub table, read with the caller's session, with the checks of the catalog's own
	 * gate (GET /ebx-data-catalog/rest/v1/gate): the asset's gate mode, its quality score against its minimum, failing high
	 * or critical rules, an anomaly in volume or freshness, an open P1 quality ticket. PASS, WARN or BLOCK; NONE when the
	 * catalog or the asset is missing. Read-only: the catalog's own endpoint records the check.
	 */
	public static Map<String, Object> gate(final Repository pRepository, final HubData pHub, final String pTable)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		final Adaptation catalog = CatalogLinks.catalog(pRepository);
		final String key = CatalogLinks.assetKey(CatalogLinks.setting("source", "EBX_REFHUB"), pHub.dataset(), pTable);
		out.put("asset", key);
		final AdaptationTable assets = catalog == null ? null : catalog.getTable(Path.parse("/root/Asset"));
		final Adaptation asset = assets == null ? null : assets.lookupAdaptationByPrimaryKey(assets.computePrimaryKey(new Object[] { key }));
		if (asset == null)
		{
			out.put("verdict", "NONE");
			out.put("reasons", java.util.Collections.singletonList(catalog == null ? "The Data Catalog is not installed" : "Not in the catalog yet: run POST /v1/catalog/sync"));
			return out;
		}
		final String mode = asset.getString(Path.parse("./gateMode")) == null ? "OFF" : asset.getString(Path.parse("./gateMode"));
		final List<String> reasons = new ArrayList<String>();
		final Object score = asset.get(Path.parse("./dqScore"));
		final Object min = asset.get(Path.parse("./gateMinScore"));
		if (score instanceof java.math.BigDecimal && min instanceof java.math.BigDecimal && ((java.math.BigDecimal) score).compareTo((java.math.BigDecimal) min) < 0)
		{
			reasons.add("Quality score " + ((java.math.BigDecimal) score).stripTrailingZeros().toPlainString() + "% is below the minimum "
				+ ((java.math.BigDecimal) min).stripTrailingZeros().toPlainString() + "%");
		}
		final Request bad = catalog.getTable(Path.parse("/root/DQRuleOccurrence")).createRequest();
		bad.setXPathFilter("./asset='" + key.replace("'", "''") + "' and ./status='BAD' and (./criticality='HIGH' or ./criticality='CRITICAL')");
		final RequestResult res = bad.execute();
		try
		{
			for (Adaptation r = res.nextAdaptation(); r != null; r = res.nextAdaptation())
			{
				reasons.add(r.getString(Path.parse("./criticality")).toLowerCase(Locale.ROOT) + " rule failing: " + r.getString(Path.parse("./name")));
			}
		}
		finally
		{
			res.close();
		}
		if ("ANOMALY".equals(asset.getString(Path.parse("./obsStatus"))))
		{
			reasons.add("Volume or freshness anomaly" + (asset.getString(Path.parse("./obsMessage")) == null ? "" : ": " + asset.getString(Path.parse("./obsMessage"))));
		}
		if (catalog.getSchemaNode().getNode(Path.parse("/root/DQIssue")) != null
			&& CatalogLinks.count(catalog, "/root/DQIssue", "./asset='" + key.replace("'", "''") + "' and ./priority='P1' and (./status='OPEN' or ./status='IN_PROGRESS')") > 0)
		{
			reasons.add("An open P1 data quality ticket");
		}
		out.put("mode", mode);
		out.put("verdict", "OFF".equals(mode) || reasons.isEmpty() ? "PASS" : "BLOCK".equals(mode) ? "BLOCK" : "WARN");
		out.put("reasons", reasons);
		out.put("dqScore", score);
		out.put("catalogGate", "/ebx-data-catalog/rest/v1/gate?asset=" + key);
		return out;
	}

	static String cut(final String pValue, final int pMax)
	{
		return pValue == null || pValue.length() <= pMax ? pValue : pValue.substring(0, pMax - 1) + "…";
	}
}
