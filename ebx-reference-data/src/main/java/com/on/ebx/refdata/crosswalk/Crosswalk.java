package com.on.ebx.refdata.crosswalk;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.on.ebx.refdata.core.ConnectorsBridge;
import com.on.ebx.refdata.core.HubData;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.PrimaryKey;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * The Reference Data Crosswalk: application code lists mapped to the enterprise reference lists of the hub.
 * <p>
 * Reference domains hold the golden values (typed in, or synchronised from a hub table such as Country so they are never
 * typed twice). Application domains hold each application's own codes, loaded by the application's connector (the
 * connector accelerator's inbound mapping) or posted to the API. Matching ({@link Matcher}) proposes a reference value
 * for every new code; proposals at or above the domain's threshold are mapped at once, the rest wait for a steward, in
 * the hub page's queue or through a change request (action {@code review}). Applications then resolve, translate and
 * receive the approved crosswalk; lineage shows where every value comes from and goes to.
 * <p>
 * Every read applies the caller's permissions; every write goes through the crosswalk trigger, so the master dataspace's
 * lock holds (only stewards write there directly; everybody else works in a change request's child dataspace).
 */
public final class Crosswalk
{
	static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.\\-]{0,63}");
	/** A field of a hub table, possibly in a group: name or group/name. */
	static final Pattern FIELD = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}(/[A-Za-z_][A-Za-z0-9_]{0,63}){0,3}");
	public static final int MAX_LOAD = 10_000;
	/** An application's code: any text without control characters (looked up by primary key, never put in an XPath). */
	static final Pattern APP_CODE = Pattern.compile("[^\\p{Cntrl}]{1,200}");

	private final HubData hub;
	private final Adaptation dataset;
	private final Session session;
	private final Locale locale;
	/** The language answers are given in (ISO 639-1, optionally with a region); null: each value's main label. */
	private String language;
	/** domain → code → language → label, read once per call. */
	private final Map<String, Map<String, Map<String, String>>> labelCache = new HashMap<String, Map<String, Map<String, String>>>();

	public Crosswalk(final HubData pHub, final Locale pLocale)
	{
		this.hub = pHub;
		this.dataset = pHub.dataset();
		this.session = pHub.session();
		this.locale = pLocale == null ? Locale.ENGLISH : pLocale;
		if (!XwPaths.installed(this.dataset))
		{
			throw new HubData.Refused(404, "This hub's data model has no crosswalk: import the module's model (release 1.4 or later)");
		}
	}

	/** Answers in this language (labels from Crosswalk: value labels, the main label when there is none); null resets. */
	public Crosswalk language(final String pLanguage)
	{
		if (pLanguage != null && !pLanguage.isEmpty() && !pLanguage.matches(CrosswalkTrigger.LANGUAGE))
		{
			throw new HubData.Refused(400, "lang: an ISO 639-1 code, optionally with a region (fr, fr-CA)");
		}
		this.language = pLanguage == null || pLanguage.isEmpty() ? null : pLanguage;
		return this;
	}

	/** The labels of a reference domain's values in every language: code → language → label (the main label included). */
	private Map<String, Map<String, String>> labels(final String pReference)
	{
		return this.labelCache.computeIfAbsent(pReference, k -> {
			final Map<String, Map<String, String>> out = new HashMap<String, Map<String, String>>();
			for (final Adaptation l : this.rows(XwPaths.VALUE_LABEL, "./domain='" + k + "'"))
			{
				out.computeIfAbsent(l.getString(XwPaths.CODE), c -> new LinkedHashMap<String, String>()).put(l.getString(XwPaths.LANGUAGE), l.getString(XwPaths.LABEL));
			}
			return out;
		});
	}

	/** Synonyms given with the translations: code → names separated by |. */
	private Map<String, String> translationSynonyms(final String pReference)
	{
		final Map<String, String> out = new HashMap<String, String>();
		for (final Adaptation l : this.rows(XwPaths.VALUE_LABEL, "./domain='" + pReference + "' and osd:is-not-null(./synonyms)"))
		{
			out.merge(l.getString(XwPaths.CODE), l.getString(XwPaths.SYNONYMS), (a, b) -> a + "|" + b);
		}
		return out;
	}

	/** Every label of one value: its main label in its language, then the translations. */
	private Map<String, String> labelsOf(final String pReference, final Adaptation pValue)
	{
		final Map<String, String> out = new LinkedHashMap<String, String>();
		out.put(pValue.getString(XwPaths.LANGUAGE) == null ? "en" : pValue.getString(XwPaths.LANGUAGE), pValue.getString(XwPaths.LABEL));
		final Map<String, String> more = this.labels(pReference).get(pValue.getString(XwPaths.CODE));
		if (more != null)
		{
			for (final Map.Entry<String, String> e : more.entrySet())
			{
				out.putIfAbsent(e.getKey(), e.getValue());
			}
		}
		return out;
	}

	/** The label in the requested language: exact (fr-CA), then the language alone (fr), then the main label. */
	private String labelOf(final String pReference, final Adaptation pValue)
	{
		if (this.language == null)
		{
			return pValue.getString(XwPaths.LABEL);
		}
		final Map<String, String> all = this.labelsOf(pReference, pValue);
		String l = all.get(this.language);
		if (l == null && this.language.contains("-"))
		{
			l = all.get(this.language.substring(0, this.language.indexOf('-')));
		}
		return l == null ? pValue.getString(XwPaths.LABEL) : l;
	}

	// ---------------------------------------------------------------- reading helpers

	private AdaptationTable table(final String pName)
	{
		return this.hub.table(pName);
	}

	private List<Adaptation> rows(final String pTable, final String pXPath)
	{
		final Request request = this.table(pTable).createRequest();
		request.setSession(this.session);
		if (pXPath != null)
		{
			request.setXPathFilter(pXPath);
		}
		final List<Adaptation> out = new ArrayList<Adaptation>();
		final RequestResult result = request.execute();
		try
		{
			for (Adaptation r = result.nextAdaptation(); r != null; r = result.nextAdaptation())
			{
				out.add(r);
			}
		}
		finally
		{
			result.close();
		}
		return out;
	}

	static String id(final String pId, final String pWhat)
	{
		if (pId == null || !Crosswalk.ID.matcher(pId).matches())
		{
			throw new HubData.Refused(400, "Invalid " + pWhat);
		}
		return pId;
	}

	private Adaptation domain(final String pId)
	{
		final Adaptation d = XwPaths.domain(this.dataset, Crosswalk.id(pId, "domain"));
		if (d == null || this.session.getPermissions().getAdaptationAccessPermission(d).isHidden())
		{
			throw new HubData.Refused(404, "No crosswalk domain " + pId);
		}
		return d;
	}

	private Adaptation applicationDomain(final String pId)
	{
		final Adaptation d = this.domain(pId);
		if (!"Application".equals(d.getString(XwPaths.KIND)))
		{
			throw new HubData.Refused(400, pId + " is a reference domain; name an application domain");
		}
		return d;
	}

	private static String s(final Adaptation pRecord, final Path pPath)
	{
		final Object v = pRecord.get(pPath);
		return v == null ? null : String.valueOf(v);
	}

	private static boolean retired(final Adaptation pRecord)
	{
		return pRecord.getSchemaNode().getNode(XwPaths.STATUS_LIFECYCLE) != null && "Retired".equals(pRecord.get(XwPaths.STATUS_LIFECYCLE));
	}

	/** The reference values of a domain, as matching candidates (retired values left out). */
	private List<Matcher.Candidate> candidates(final String pReference)
	{
		final List<Matcher.Candidate> out = new ArrayList<Matcher.Candidate>();
		for (final Adaptation v : this.rows(XwPaths.REFERENCE_VALUE, "./domain='" + pReference + "'"))
		{
			if (!Crosswalk.retired(v))
			{
				// names in every language count: "Allemagne" finds DE as surely as "Germany"
				final StringBuilder names = new StringBuilder(v.getString(XwPaths.SYNONYMS) == null ? "" : v.getString(XwPaths.SYNONYMS));
				final Map<String, String> translations = this.labels(pReference).get(v.getString(XwPaths.CODE));
				final String more = this.translationSynonyms(pReference).get(v.getString(XwPaths.CODE));
				if (more != null)
				{
					names.append('|').append(more);
				}
				if (translations != null)
				{
					for (final String t : translations.values())
					{
						names.append('|').append(t);
					}
				}
				out.add(new Matcher.Candidate(v.getString(XwPaths.CODE), v.getString(XwPaths.LABEL), names.toString()));
			}
		}
		return out;
	}

	/** What stewards already approved in the other applications of the same reference domain: compact text → reference code. */
	private Map<String, String> approvedElsewhere(final String pReference, final String pExcept)
	{
		final Map<String, String> out = new HashMap<String, String>();
		for (final Adaptation d : this.rows(XwPaths.DOMAIN, "./parentDomain='" + pReference + "'"))
		{
			final String id = d.getString(XwPaths.ID);
			if (id.equals(pExcept))
			{
				continue;
			}
			for (final Adaptation a : this.rows(XwPaths.APPLICATION_VALUE, "./domain='" + id + "' and ./status='Mapped'"))
			{
				final String code = XwPaths.codeOf(this.dataset, a.getString(XwPaths.REFERENCE_VALUE_FIELD));
				// a steward's approval only: what matching mapped on its own teaches nothing new
				final String by = a.getString(XwPaths.APPROVED_BY);
				if (code == null || by == null || by.startsWith("matching"))
				{
					continue;
				}
				for (final Path p : new Path[] { XwPaths.SOURCE_CODE, XwPaths.SOURCE_LABEL })
				{
					final String t = Matcher.compact(a.getString(p));
					if (!t.isEmpty())
					{
						out.putIfAbsent(t, code);
					}
				}
			}
		}
		return out;
	}

	private Map<String, Object> domainJson(final Adaptation pDomain)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("id", pDomain.getString(XwPaths.ID));
		out.put("label", pDomain.getString(XwPaths.LABEL));
		out.put("kind", pDomain.getString(XwPaths.KIND));
		out.put("category", pDomain.getString(XwPaths.CATEGORY_FIELD));
		out.put("referenceDomain", pDomain.getString(XwPaths.PARENT_DOMAIN));
		out.put("application", pDomain.getString(XwPaths.APPLICATION));
		out.put("applicationDomainName", pDomain.getString(XwPaths.APPLICATION_NAME));
		out.put("inboundMapping", pDomain.getString(XwPaths.INBOUND));
		out.put("outboundMapping", pDomain.getString(XwPaths.OUTBOUND));
		out.put("hubTable", pDomain.getString(XwPaths.HUB_TABLE));
		out.put("standard", pDomain.getString(XwPaths.STANDARD));
		out.put("matchPolicy", pDomain.getString(XwPaths.POLICY));
		out.put("autoApproveAt", pDomain.get(XwPaths.AUTO_APPROVE));
		out.put("sensitive", Boolean.valueOf(Boolean.TRUE.equals(pDomain.get(XwPaths.SENSITIVE))));
		if (pDomain.getSchemaNode().getNode(XwPaths.SOURCE) != null && "Reference".equals(pDomain.getString(XwPaths.KIND)))
		{
			out.put("scope", CrosswalkTrigger.effectiveScope(pDomain));
			out.put("values", Subscriptions.describe(pDomain));
			out.put("codePattern", pDomain.getString(XwPaths.CODE_PATTERN));
		}
		return out;
	}

	public boolean sensitive(final String pDomain)
	{
		final Adaptation d = this.domain(pDomain);
		if (Boolean.TRUE.equals(d.get(XwPaths.SENSITIVE)))
		{
			return true;
		}
		final String parent = d.getString(XwPaths.PARENT_DOMAIN);
		final Adaptation p = parent == null ? null : XwPaths.domain(this.dataset, parent);
		return p != null && Boolean.TRUE.equals(p.get(XwPaths.SENSITIVE));
	}

	// ---------------------------------------------------------------- overview

	/** One SQL aggregate over the hub dataset (EBX SQL), with the caller's permissions: rows as arrays. */
	private List<Object[]> sql(final String pSql)
	{
		final com.orchestranetworks.query.Query<com.orchestranetworks.query.Tuple> query = this.dataset.createQuery(pSql);
		query.setSession(this.session);
		final List<Object[]> out = new ArrayList<Object[]>();
		try (com.orchestranetworks.query.QueryResult<com.orchestranetworks.query.Tuple> result = query.getResult())
		{
			for (final com.orchestranetworks.query.Tuple t : result)
			{
				out.add(t.toArray());
			}
		}
		return out;
	}

	private static int number(final Object pValue)
	{
		return pValue instanceof Number ? ((Number) pValue).intValue() : 0;
	}

	/** The languages a domain asks for (its Languages field), the main label's language first. */
	static List<String> languages(final String pLanguages)
	{
		final List<String> out = new ArrayList<String>();
		if (pLanguages != null)
		{
			for (final String l : pLanguages.split(","))
			{
				if (!l.trim().isEmpty() && !out.contains(l.trim()))
				{
					out.add(l.trim());
				}
			}
		}
		return out;
	}

	/**
	 * Categories, domains and coverage, a page at a time: totals over the whole crosswalk, the categories with their
	 * number of domains, and one page of reference domains (filtered by category and text) with their applications,
	 * mapping status and missing translations. Counts come from SQL aggregates, so the page costs the same with
	 * 10 domains or 10,000.
	 */
	public Map<String, Object> overview(final String pCategory, final String pText, final int pOffset, final int pLimit)
	{
		final int limit = pLimit <= 0 || pLimit > 200 ? 25 : pLimit;
		final int offset = Math.max(0, pOffset);
		if (pCategory != null && !pCategory.isEmpty())
		{
			Crosswalk.id(pCategory, "category");
		}
		if (pText != null && (pText.length() > 100 || pText.contains("'") || pText.contains("\"")))
		{
			throw new HubData.Refused(400, "q: up to 100 characters, without quotes");
		}
		// counts, whole crosswalk
		final Map<String, Map<String, Integer>> statuses = new HashMap<String, Map<String, Integer>>();
		for (final Object[] r : this.sql("SELECT FK_AS_STRING(t.domain), t.status, COUNT(*) FROM XwApplicationValue t GROUP BY FK_AS_STRING(t.domain), t.status"))
		{
			statuses.computeIfAbsent(String.valueOf(r[0]), k -> new LinkedHashMap<String, Integer>()).put(String.valueOf(r[1]), Crosswalk.number(r[2]));
		}
		final Map<String, Integer> values = new HashMap<String, Integer>();
		for (final Object[] r : this.sql("SELECT FK_AS_STRING(t.domain), COUNT(*) FROM XwReferenceValue t GROUP BY FK_AS_STRING(t.domain)"))
		{
			values.put(String.valueOf(r[0]), Crosswalk.number(r[1]));
		}
		final Map<String, Map<String, Integer>> translated = new HashMap<String, Map<String, Integer>>();
		for (final Object[] r : this.sql("SELECT FK_AS_STRING(t.domain), t.\"language\", COUNT(*) FROM XwValueLabel t GROUP BY FK_AS_STRING(t.domain), t.\"language\""))
		{
			translated.computeIfAbsent(String.valueOf(r[0]), k -> new HashMap<String, Integer>()).put(String.valueOf(r[1]), Crosswalk.number(r[2]));
		}
		final Map<String, Integer> perCategory = new HashMap<String, Integer>();
		int referenceDomains = 0;
		int applicationDomains = 0;
		for (final Object[] r : this.sql("SELECT t.kind, FK_AS_STRING(t.category), COUNT(*) FROM XwDomain t GROUP BY t.kind, FK_AS_STRING(t.category)"))
		{
			if ("Reference".equals(r[0]))
			{
				referenceDomains += Crosswalk.number(r[2]);
				perCategory.merge(r[1] == null ? "" : String.valueOf(r[1]), Crosswalk.number(r[2]), Integer::sum);
			}
			else
			{
				applicationDomains += Crosswalk.number(r[2]);
			}
		}
		int total = 0;
		int mapped = 0;
		int waiting = 0;
		for (final Map<String, Integer> st : statuses.values())
		{
			for (final Map.Entry<String, Integer> e : st.entrySet())
			{
				total += e.getValue().intValue();
				if ("Mapped".equals(e.getKey()))
				{
					mapped += e.getValue().intValue();
				}
				else if (!"Rejected".equals(e.getKey()))
				{
					waiting += e.getValue().intValue();
				}
			}
		}
		// one page of reference domains
		final StringBuilder filter = new StringBuilder("./kind='Reference'");
		if (pCategory != null && !pCategory.isEmpty())
		{
			filter.append(" and ./category='").append(pCategory).append("'");
		}
		if (pText != null && !pText.trim().isEmpty())
		{
			final String t = pText.trim();
			filter.append(" and (osd:contains-case-insensitive(./id,'").append(t).append("') or osd:contains-case-insensitive(./label,'").append(t)
				.append("') or osd:contains-case-insensitive(./standard,'").append(t).append("'))");
		}
		final Request request = this.table(XwPaths.DOMAIN).createRequest();
		request.setSession(this.session);
		request.setXPathFilter(filter.toString());
		request.setSortCriteria(new com.onwbp.adaptation.RequestSortCriteria().add(XwPaths.ORDER).add(XwPaths.ID));
		final List<Adaptation> page = new ArrayList<Adaptation>();
		final int matching;
		final RequestResult result = request.execute();
		try
		{
			matching = result.getSize();
			int i = 0;
			for (Adaptation r = result.nextAdaptation(); r != null && page.size() < limit; r = result.nextAdaptation())
			{
				if (i++ >= offset)
				{
					page.add(r);
				}
			}
		}
		finally
		{
			result.close();
		}
		final List<Map<String, Object>> refs = new ArrayList<Map<String, Object>>();
		final StringBuilder parents = new StringBuilder();
		for (final Adaptation d : page)
		{
			final String id = d.getString(XwPaths.ID);
			final Map<String, Object> r = this.domainJson(d);
			r.put("values", values.getOrDefault(id, 0));
			final List<String> langs = Crosswalk.languages(d.getString(XwPaths.LANGUAGES));
			r.put("languages", langs);
			final Map<String, Integer> missing = new LinkedHashMap<String, Integer>();
			for (int k = 1; k < langs.size(); k++)
			{
				final int have = translated.getOrDefault(id, new HashMap<String, Integer>()).getOrDefault(langs.get(k), 0);
				missing.put(langs.get(k), Math.max(0, values.getOrDefault(id, 0) - have));
			}
			r.put("missingTranslations", missing);
			r.put("applications", new ArrayList<Object>());
			refs.add(r);
			parents.append(parents.length() == 0 ? "" : " or ").append("./parentDomain='").append(id).append("'");
		}
		if (parents.length() > 0)
		{
			for (final Adaptation d : this.rows(XwPaths.DOMAIN, parents.toString()))
			{
				final Map<String, Object> a = this.domainJson(d);
				final Map<String, Integer> st = statuses.getOrDefault(d.getString(XwPaths.ID), new LinkedHashMap<String, Integer>());
				int n = 0;
				for (final Integer i : st.values())
				{
					n += i.intValue();
				}
				a.put("total", n);
				for (final String k : new String[] { "Mapped", "Proposed", "Unmapped", "Rejected" })
				{
					a.put(k.toLowerCase(Locale.ROOT), st.getOrDefault(k, 0));
				}
				a.put("coverage", n == 0 ? null : Integer.valueOf((int) Math.floor(100.0 * st.getOrDefault("Mapped", 0) / n)));
				a.put("language", d.getString(XwPaths.LANGUAGES));
				for (final Map<String, Object> r : refs)
				{
					if (r.get("id").equals(d.getString(XwPaths.PARENT_DOMAIN)))
					{
						@SuppressWarnings("unchecked")
						final List<Object> apps = (List<Object>) r.get("applications");
						apps.add(a);
					}
				}
			}
		}
		final List<Map<String, Object>> categories = new ArrayList<Map<String, Object>>();
		final List<Adaptation> cats = this.rows(XwPaths.CATEGORY, null);
		cats.sort((x, y) -> {
			final Integer ox = (Integer) x.get(XwPaths.ORDER);
			final Integer oy = (Integer) y.get(XwPaths.ORDER);
			final int c = Integer.compare(ox == null ? 9999 : ox.intValue(), oy == null ? 9999 : oy.intValue());
			return c != 0 ? c : x.getString(XwPaths.ID).compareTo(y.getString(XwPaths.ID));
		});
		for (final Adaptation c : cats)
		{
			final Map<String, Object> m = new LinkedHashMap<String, Object>();
			m.put("id", c.getString(XwPaths.ID));
			m.put("label", c.getString(XwPaths.LABEL));
			m.put("owner", c.getString(Path.parse("./owner")));
			m.put("stewardRole", c.getString(XwPaths.STEWARD_ROLE));
			m.put("domains", perCategory.getOrDefault(c.getString(XwPaths.ID), 0));
			categories.add(m);
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("categories", categories);
		out.put("referenceDomains", referenceDomains);
		out.put("applicationDomains", applicationDomains);
		out.put("applications", this.sql("SELECT COUNT(DISTINCT t.application) FROM XwDomain t WHERE t.kind = 'Application'").get(0)[0]);
		out.put("applicationValues", total);
		out.put("mapped", mapped);
		out.put("waiting", waiting);
		out.put("coverage", total == 0 ? null : Integer.valueOf((int) Math.floor(100.0 * mapped / total)));
		out.put("connectors", Boolean.valueOf(ConnectorsBridge.available()));
		out.put("matching", matching);
		out.put("offset", offset);
		out.put("limit", limit);
		out.put("domains", refs);
		return out;
	}

	/** The whole overview's first page (MCP and older callers). */
	public Map<String, Object> overview()
	{
		return this.overview(null, null, 0, 25);
	}

	/** The values of a domain: reference values with their attributes, or application values with their mapping. */
	public Map<String, Object> values(final String pDomain, final String pStatus)
	{
		final Adaptation d = this.domain(pDomain);
		final Map<String, Object> out = this.domainJson(d);
		final List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
		if ("Reference".equals(d.getString(XwPaths.KIND)))
		{
			for (final Adaptation v : this.rows(XwPaths.REFERENCE_VALUE, "./domain='" + pDomain + "'"))
			{
				final Map<String, Object> m = this.valueJson(v);
				list.add(m);
			}
			out.put("attributes", this.attributeDefs(pDomain));
		}
		else
		{
			if (pStatus != null && !pStatus.matches("Mapped|Proposed|Unmapped|Rejected"))
			{
				throw new HubData.Refused(400, "status must be Mapped, Proposed, Unmapped or Rejected");
			}
			for (final Adaptation a : this.rows(XwPaths.APPLICATION_VALUE, "./domain='" + pDomain + "'" + (pStatus == null ? "" : " and ./status='" + pStatus + "'")))
			{
				list.add(this.appValueJson(a));
			}
		}
		out.put("values", list);
		return out;
	}

	private Map<String, Object> valueJson(final Adaptation pValue)
	{
		final String domain = pValue.getString(XwPaths.DOMAIN_FIELD);
		final Map<String, Object> m = new LinkedHashMap<String, Object>();
		m.put("code", pValue.getString(XwPaths.CODE));
		m.put("label", this.labelOf(domain, pValue));
		m.put("language", pValue.getString(XwPaths.LANGUAGE));
		m.put("labels", this.labelsOf(domain, pValue));
		m.put("golden", pValue.get(XwPaths.GOLDEN));
		m.put("parent", pValue.getString(XwPaths.PARENT_CODE));
		m.put("synonyms", pValue.getString(XwPaths.SYNONYMS));
		m.put("hubKey", pValue.getString(XwPaths.HUB_KEY));
		m.put("retired", Boolean.valueOf(Crosswalk.retired(pValue)));
		return m;
	}

	private Map<String, Object> appValueJson(final Adaptation pValue)
	{
		final Map<String, Object> m = new LinkedHashMap<String, Object>();
		m.put("code", pValue.getString(XwPaths.SOURCE_CODE));
		m.put("label", pValue.getString(XwPaths.SOURCE_LABEL));
		m.put("status", pValue.getString(XwPaths.STATUS));
		m.put("value", XwPaths.codeOf(this.dataset, pValue.getString(XwPaths.REFERENCE_VALUE_FIELD)));
		m.put("proposed", XwPaths.codeOf(this.dataset, pValue.getString(XwPaths.PROPOSED_VALUE)));
		final String shown = m.get("value") != null ? pValue.getString(XwPaths.REFERENCE_VALUE_FIELD) : pValue.getString(XwPaths.PROPOSED_VALUE);
		if (shown != null)
		{
			final Adaptation ref = this.table(XwPaths.REFERENCE_VALUE).lookupAdaptationByPrimaryKey(PrimaryKey.parseString(shown));
			m.put("valueLabel", ref == null ? null : this.labelOf(ref.getString(XwPaths.DOMAIN_FIELD), ref));
		}
		m.put("method", pValue.getString(XwPaths.METHOD));
		m.put("confidence", pValue.get(XwPaths.CONFIDENCE));
		m.put("candidates", pValue.getString(XwPaths.CANDIDATES));
		m.put("approvedBy", pValue.getString(XwPaths.APPROVED_BY));
		m.put("approvedAt", pValue.get(XwPaths.APPROVED_AT));
		m.put("lastSeen", pValue.get(XwPaths.LAST_SEEN));
		m.put("occurrences", pValue.get(XwPaths.OCCURRENCES));
		m.put("note", pValue.getString(XwPaths.NOTE));
		return m;
	}

	private List<Map<String, Object>> attributeDefs(final String pReference)
	{
		final List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
		final List<Adaptation> rows = this.rows(XwPaths.ATTRIBUTE, "./domain='" + pReference + "'");
		rows.sort((a, b) -> {
			final Integer oa = (Integer) a.get(XwPaths.ORDER);
			final Integer ob = (Integer) b.get(XwPaths.ORDER);
			return Integer.compare(oa == null ? 9999 : oa.intValue(), ob == null ? 9999 : ob.intValue());
		});
		for (final Adaptation a : rows)
		{
			final Map<String, Object> m = new LinkedHashMap<String, Object>();
			m.put("name", a.getString(XwPaths.NAME));
			m.put("label", a.getString(XwPaths.LABEL));
			m.put("type", a.getString(XwPaths.TYPE));
			m.put("required", a.get(XwPaths.REQUIRED));
			m.put("hubField", a.getString(XwPaths.HUB_FIELD));
			out.add(m);
		}
		return out;
	}

	/** The response attributes of one reference value: from the hub record (hub field) or typed in (attribute values). */
	private Map<String, Object> attributes(final String pReference, final Adaptation pValue)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		final Adaptation d = XwPaths.domain(this.dataset, pReference);
		Adaptation hubRecord = null;
		final String hubTable = d == null ? null : d.getString(XwPaths.HUB_TABLE);
		final String hubKey = pValue.getString(XwPaths.HUB_KEY);
		if (hubTable != null && hubKey != null)
		{
			try
			{
				hubRecord = this.hub.record(this.sourceTable(d, hubTable), hubKey);
			}
			catch (final HubData.Refused ex)
			{
				hubRecord = null;
			}
		}
		final AdaptationTable values = this.table(XwPaths.ATTRIBUTE_VALUE);
		for (final Map<String, Object> def : this.attributeDefs(pReference))
		{
			final String name = (String) def.get("name");
			Object v = null;
			final String hubField = (String) def.get("hubField");
			if (hubRecord != null && hubField != null && Crosswalk.FIELD.matcher(hubField).matches()
				&& hubRecord.getSchemaNode().getNode(Path.parse("./" + hubField)) != null)
			{
				v = hubRecord.get(Path.parse("./" + hubField));
				if (v == null)
				{
					// a field left at its default (e.g. the lifecycle status Active) answers with the default
					v = hubRecord.getSchemaNode().getNode(Path.parse("./" + hubField)).getDefaultValue();
				}
			}
			if (v == null)
			{
				final Adaptation av = values.lookupAdaptationByPrimaryKey(values.computePrimaryKey(new Object[] { pReference, pValue.getString(XwPaths.CODE), name }));
				v = av == null ? null : av.getString(XwPaths.VALUE);
			}
			out.put(name, v instanceof Collection ? String.join(", ", Crosswalk.strings((Collection<?>) v)) : v == null ? null : String.valueOf(v));
		}
		return out;
	}

	static List<String> strings(final Collection<?> pValues)
	{
		final List<String> out = new ArrayList<String>();
		for (final Object o : pValues)
		{
			if (o != null)
			{
				out.add(String.valueOf(o));
			}
		}
		return out;
	}

	/** A value of the attribute's type. */
	static boolean typed(final String pType, final String pValue)
	{
		if (pType == null || "Text".equals(pType) || "Code".equals(pType))
		{
			return true;
		}
		switch (pType)
		{
		case "Number":
			try
			{
				new BigDecimal(pValue.trim());
				return true;
			}
			catch (final NumberFormatException ex)
			{
				return false;
			}
		case "Date":
			return pValue.trim().matches("\\d{4}-\\d{2}-\\d{2}");
		case "Boolean":
			return pValue.trim().matches("(?i)true|false|yes|no");
		default:
			return true;
		}
	}

	// ---------------------------------------------------------------- writes

	private interface Work
	{
		void run(com.orchestranetworks.service.ProcedureContext pContext) throws Exception;
	}

	/** Writes with all privileges: set only by module code that already checked the request (a registration's prepare step, in its own dataspace). */
	private boolean privileged;

	Crosswalk privileged()
	{
		this.privileged = true;
		return this;
	}

	private void write(final Work pWork)
	{
		final ProcedureResult done = ProgrammaticService.createForSession(this.session, this.dataset.getHome()).execute(pContext -> {
			if (this.privileged)
			{
				pContext.setAllPrivileges(true);
			}
			pWork.run(pContext);
		});
		if (done.hasFailed())
		{
			final OperationException ex = done.getException();
			final String message = ex == null ? "The change failed" : ex.getMessage();
			throw new HubData.Refused(message != null && (message.contains("change request") || message.contains("request a review")) ? 403 : 409, message);
		}
	}

	/**
	 * The table a reference domain's values are indexed from: a hub table, or (Linked, Subscription) a table of another
	 * dataset, opened with the caller's session so that a list the caller may not read stays unread.
	 */
	AdaptationTable sourceTable(final Adaptation pDomain, final String pTable)
	{
		final String dataset = Crosswalk.s(pDomain, XwPaths.SOURCE_DATASET);
		if (dataset == null || dataset.equals(this.dataset.getAdaptationName().getStringName()))
		{
			return this.hub.table(pTable);
		}
		final String dataspace = Crosswalk.s(pDomain, XwPaths.SOURCE_DATASPACE);
		if (!dataset.matches("[A-Za-z0-9_.\\-]{1,64}") || dataspace != null && !dataspace.matches("[A-Za-z0-9_.\\-]{1,64}")
			|| !pTable.matches("[A-Za-z_][A-Za-z0-9_]*(/[A-Za-z_][A-Za-z0-9_]*){0,3}"))
		{
			throw new HubData.Refused(400, "Invalid source of " + pDomain.getString(XwPaths.ID));
		}
		final com.onwbp.adaptation.AdaptationHome home = dataspace == null ? this.dataset.getHome()
			: this.dataset.getHome().getRepository().lookupHome(com.orchestranetworks.instance.HomeKey.forBranchName(dataspace));
		final Adaptation other = home == null || !home.isOpen() ? null : home.findAdaptationOrNull(com.onwbp.adaptation.AdaptationName.forName(dataset));
		if (other == null)
		{
			throw new HubData.Refused(404, pDomain.getString(XwPaths.ID) + ": no dataset " + dataset + (dataspace == null ? "" : " in dataspace " + dataspace));
		}
		final com.orchestranetworks.schema.SchemaNode node = other.getSchemaNode().getNode(Path.parse("/root/" + pTable));
		if (node == null || !node.isTableNode())
		{
			throw new HubData.Refused(404, pDomain.getString(XwPaths.ID) + ": no table " + pTable + " in " + dataset);
		}
		if (this.session.getPermissions().getNodeAccessPermission(node, other).isHidden())
		{
			throw new HubData.Refused(403, "You may not read " + dataset + "/" + pTable);
		}
		return other.getTable(Path.parse("/root/" + pTable));
	}

	/** Synchronises a hub-backed reference domain from its hub table: new values created, labels and synonyms kept current, gone values retired. */
	public Map<String, Object> syncHub(final String pReference)
	{
		final Adaptation d = this.domain(pReference);
		final String hubTable = d.getString(XwPaths.HUB_TABLE);
		if (!"Reference".equals(d.getString(XwPaths.KIND)) || hubTable == null)
		{
			throw new HubData.Refused(400, pReference + " is not a reference domain backed by a table (hub, subscription or linked)");
		}
		final String codeField = d.getString(XwPaths.HUB_CODE);
		final String labelField = d.getString(XwPaths.HUB_LABEL);
		final List<String> alt = new ArrayList<String>();
		if (d.getString(XwPaths.HUB_ALT) != null)
		{
			for (final String f : d.getString(XwPaths.HUB_ALT).split(","))
			{
				if (!f.trim().isEmpty())
				{
					alt.add(f.trim());
				}
			}
		}
		for (final String f : Crosswalk.concat(codeField, labelField, alt))
		{
			if (f != null && !Crosswalk.FIELD.matcher(f).matches())
			{
				throw new HubData.Refused(400, "Invalid hub field " + f);
			}
		}
		final AdaptationTable source = this.sourceTable(d, hubTable);
		final Map<String, Object[]> wanted = new LinkedHashMap<String, Object[]>();
		final Request request = source.createRequest();
		request.setSession(this.session);
		final RequestResult result = request.execute();
		try
		{
			for (Adaptation r = result.nextAdaptation(); r != null; r = result.nextAdaptation())
			{
				final Object code = Crosswalk.field(r, codeField);
				if (code == null || String.valueOf(code).trim().isEmpty())
				{
					continue;
				}
				final Object label = labelField == null ? null : Crosswalk.field(r, labelField);
				final List<String> syn = new ArrayList<String>();
				for (final String f : alt)
				{
					final Object v = Crosswalk.field(r, f);
					final Collection<?> all = v instanceof Collection ? (Collection<?>) v : v == null ? java.util.Collections.emptyList() : java.util.Collections.singletonList(v);
					for (final Object o : all)
					{
						final String t = o == null ? "" : String.valueOf(o).replace('|', '/').trim();
						if (!t.isEmpty() && !syn.contains(t) && t.length() <= 200)
						{
							syn.add(t);
						}
					}
				}
				final boolean hubRetired = Crosswalk.retired(r);
				wanted.put(String.valueOf(code).trim(),
					new Object[] { label == null ? String.valueOf(code) : String.valueOf(label), String.join("|", syn), r.getOccurrencePrimaryKey().format(),
						Boolean.valueOf(hubRetired) });
			}
		}
		finally
		{
			result.close();
		}
		final AdaptationTable values = this.table(XwPaths.REFERENCE_VALUE);
		final Map<String, Adaptation> existing = new HashMap<String, Adaptation>();
		for (final Adaptation v : this.rows(XwPaths.REFERENCE_VALUE, "./domain='" + pReference + "'"))
		{
			existing.put(v.getString(XwPaths.CODE), v);
		}
		final int[] counts = new int[4]; // created, updated, retired, unchanged
		this.write(pContext -> {
			for (final Map.Entry<String, Object[]> e : wanted.entrySet())
			{
				final Object[] w = e.getValue();
				final Adaptation v = existing.remove(e.getKey());
				final boolean retire = Boolean.TRUE.equals(w[3]);
				if (v == null)
				{
					final ValueContextForUpdate c = pContext.getContextForNewOccurrence(values);
					c.setValue(pReference, XwPaths.DOMAIN_FIELD);
					c.setValue(e.getKey(), XwPaths.CODE);
					c.setValue(w[0], XwPaths.LABEL);
					c.setValue(((String) w[1]).isEmpty() ? null : w[1], XwPaths.SYNONYMS);
					c.setValue(w[2], XwPaths.HUB_KEY);
					if (retire)
					{
						c.setValue("Retired", XwPaths.STATUS_LIFECYCLE);
					}
					pContext.doCreateOccurrence(c, values);
					counts[0]++;
				}
				else if (!String.valueOf(w[0]).equals(v.getString(XwPaths.LABEL)) || !Crosswalk.same(w[1], v.getString(XwPaths.SYNONYMS))
					|| !String.valueOf(w[2]).equals(v.getString(XwPaths.HUB_KEY)) || retire != Crosswalk.retired(v))
				{
					final ValueContextForUpdate c = pContext.getContext(v.getAdaptationName());
					c.setValue(w[0], XwPaths.LABEL);
					c.setValue(((String) w[1]).isEmpty() ? null : w[1], XwPaths.SYNONYMS);
					c.setValue(w[2], XwPaths.HUB_KEY);
					c.setValue(retire ? "Retired" : "Active", XwPaths.STATUS_LIFECYCLE);
					pContext.doModifyContent(v, c);
					counts[1]++;
				}
				else
				{
					counts[3]++;
				}
			}
			for (final Adaptation gone : existing.values())
			{
				if (gone.getString(XwPaths.HUB_KEY) != null && !Crosswalk.retired(gone))
				{
					final ValueContextForUpdate c = pContext.getContext(gone.getAdaptationName());
					c.setValue("Retired", XwPaths.STATUS_LIFECYCLE);
					c.setValue("No longer in " + hubTable + " (synchronised " + new Date() + ")", Path.parse("./lifecycle/changeNote"));
					pContext.doModifyContent(gone, c);
					counts[2]++;
				}
			}
		});
		final String summary = counts[0] + " created, " + counts[1] + " updated, " + counts[2] + " retired, " + counts[3] + " unchanged";
		try
		{
			this.write(pContext -> {
				final ValueContextForUpdate c = pContext.getContext(d.getAdaptationName());
				c.setValue(new Date(), XwPaths.LAST_SYNC);
				c.setValue(summary, XwPaths.LAST_SYNC_RESULT);
				pContext.doModifyContent(d, c);
			});
		}
		catch (final HubData.Refused ex)
		{
			// the values are indexed; the date of the indexing is informative only
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pReference);
		out.put("hubTable", hubTable);
		out.put("source", Crosswalk.s(d, XwPaths.SOURCE));
		out.put("sourceDataset", Crosswalk.s(d, XwPaths.SOURCE_DATASET));
		out.put("created", counts[0]);
		out.put("updated", counts[1]);
		out.put("retired", counts[2]);
		out.put("unchanged", counts[3]);
		return out;
	}

	private static boolean same(final Object pA, final String pB)
	{
		final String a = pA == null ? "" : String.valueOf(pA);
		return a.equals(pB == null ? "" : pB);
	}

	private static List<String> concat(final String pA, final String pB, final List<String> pRest)
	{
		final List<String> out = new ArrayList<String>();
		out.add(pA);
		out.add(pB);
		out.addAll(pRest);
		return out;
	}

	private static Object field(final Adaptation pRecord, final String pField)
	{
		if (pField == null || pRecord.getSchemaNode().getNode(Path.parse("./" + pField)) == null)
		{
			return null;
		}
		return pRecord.get(Path.parse("./" + pField));
	}

	/**
	 * Loads an application's codes (each {code, label}): new codes are created Unmapped, known ones are marked seen again,
	 * then matching runs on what is not mapped yet.
	 */
	public Map<String, Object> load(final String pDomain, final List<Object> pRows, final boolean pPropose)
	{
		final Adaptation d = this.applicationDomain(pDomain);
		if (pRows == null || pRows.isEmpty())
		{
			throw new HubData.Refused(400, "values: a list of {code, label}");
		}
		if (pRows.size() > Crosswalk.MAX_LOAD)
		{
			throw new HubData.Refused(413, "At most " + Crosswalk.MAX_LOAD + " values per load");
		}
		final Map<String, String> incoming = new LinkedHashMap<String, String>();
		for (final Object o : pRows)
		{
			if (!(o instanceof Map))
			{
				throw new HubData.Refused(400, "values: each item is an object {code, label}");
			}
			final Map<?, ?> m = (Map<?, ?>) o;
			final Object code = m.get("code");
			final Object label = m.get("label");
			final String c = code == null ? "" : String.valueOf(code).trim();
			if (c.isEmpty() || !Crosswalk.APP_CODE.matcher(c).matches())
			{
				throw new HubData.Refused(400, "Invalid code: " + (c.length() > 40 ? c.substring(0, 40) + "…" : c));
			}
			incoming.put(c, label == null ? null : String.valueOf(label).trim());
		}
		final AdaptationTable table = this.table(XwPaths.APPLICATION_VALUE);
		final Date now = new Date();
		final int[] counts = new int[2];
		this.write(pContext -> {
			for (final Map.Entry<String, String> e : incoming.entrySet())
			{
				final Adaptation a = table.lookupAdaptationByPrimaryKey(table.computePrimaryKey(new Object[] { pDomain, e.getKey() }));
				if (a == null)
				{
					final ValueContextForUpdate c = pContext.getContextForNewOccurrence(table);
					c.setValue(pDomain, XwPaths.DOMAIN_FIELD);
					c.setValue(e.getKey(), XwPaths.SOURCE_CODE);
					c.setValue(e.getValue(), XwPaths.SOURCE_LABEL);
					c.setValue("Unmapped", XwPaths.STATUS);
					c.setValue(now, XwPaths.FIRST_SEEN);
					c.setValue(now, XwPaths.LAST_SEEN);
					c.setValue(Integer.valueOf(1), XwPaths.OCCURRENCES);
					pContext.doCreateOccurrence(c, table);
					counts[0]++;
				}
				else
				{
					final ValueContextForUpdate c = pContext.getContext(a.getAdaptationName());
					if (e.getValue() != null)
					{
						c.setValue(e.getValue(), XwPaths.SOURCE_LABEL);
					}
					c.setValue(now, XwPaths.LAST_SEEN);
					final Integer n = (Integer) a.get(XwPaths.OCCURRENCES);
					c.setValue(Integer.valueOf(n == null ? 1 : n.intValue() + 1), XwPaths.OCCURRENCES);
					pContext.doModifyContent(a, c);
					counts[1]++;
				}
			}
		});
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("application", d.getString(XwPaths.APPLICATION));
		out.put("received", incoming.size());
		out.put("created", counts[0]);
		out.put("seenAgain", counts[1]);
		if (pPropose)
		{
			out.put("matching", this.propose(pDomain, false));
		}
		return out;
	}

	/** Loads the application's codes through its connector (the inbound mapping of the connector accelerator), then matches them. */
	public Map<String, Object> loadFromConnector(final String pDomain, final boolean pDryRun)
	{
		final Adaptation d = this.applicationDomain(pDomain);
		final String mapping = d.getString(XwPaths.INBOUND);
		if (mapping == null)
		{
			throw new HubData.Refused(400, pDomain + " has no inbound mapping: name the connector mapping that loads its values, or post them to /crosswalk/" + pDomain + "/load");
		}
		if (!ConnectorsBridge.available())
		{
			throw new HubData.Refused(503, "The connector accelerator is not started on this server");
		}
		final String mappingId = this.mappingId(mapping);
		final Map<String, Object> run;
		try
		{
			run = ConnectorsBridge.sync(this.session, mappingId, null, Crosswalk.MAX_LOAD, pDryRun);
		}
		catch (final java.io.IOException ex)
		{
			throw new HubData.Refused(502, "Connector mapping " + mapping + ": " + ex.getMessage());
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("application", d.getString(XwPaths.APPLICATION));
		out.put("mapping", mapping);
		out.put("mappingId", mappingId);
		out.put("dryRun", Boolean.valueOf(pDryRun));
		final Map<String, Object> summary = new LinkedHashMap<String, Object>();
		for (final String k : new String[] { "status", "runId", "count", "created", "updated", "unchanged", "ok", "errors", "skipped", "noData", "truncated", "message", "error" })
		{
			if (run.containsKey(k))
			{
				summary.put(k, run.get(k));
			}
		}
		out.put("connector", summary);
		if (!pDryRun)
		{
			// one feed may carry several lists of the application (countries, currencies…): match every domain it loads
			final List<Object> matching = new ArrayList<Object>();
			for (final Adaptation other : this.rows(XwPaths.DOMAIN, "./kind='Application'"))
			{
				if (mapping.equals(other.getString(XwPaths.INBOUND)))
				{
					matching.add(this.propose(other.getString(XwPaths.ID), false));
				}
			}
			out.put("matching", matching);
		}
		return out;
	}

	/** A connector mapping named by its id, or by its label (ids differ from one server to the next). */
	private String mappingId(final String pMapping)
	{
		if (pMapping.matches("[0-9]+"))
		{
			return pMapping;
		}
		final Map<String, Object> list;
		try
		{
			list = ConnectorsBridge.call(this.session, "connectors_mappings_list", new LinkedHashMap<String, Object>());
		}
		catch (final java.io.IOException ex)
		{
			throw new HubData.Refused(502, "The connector mappings could not be listed: " + ex.getMessage());
		}
		for (final Object v : list.values())
		{
			if (v instanceof List)
			{
				for (final Object m : (List<?>) v)
				{
					if (m instanceof Map && pMapping.equals(String.valueOf(((Map<?, ?>) m).get("label"))))
					{
						return String.valueOf(((Map<?, ?>) m).get("id"));
					}
				}
			}
		}
		throw new HubData.Refused(404, "No connector mapping labelled " + pMapping + ": install the crosswalk demo or create the mapping");
	}

	/** Matches the application values not mapped yet (and, with {@code pRematch}, the pending proposals again). */
	public Map<String, Object> propose(final String pDomain, final boolean pRematch)
	{
		final Adaptation d = this.applicationDomain(pDomain);
		final String reference = d.getString(XwPaths.PARENT_DOMAIN);
		final Integer threshold = (Integer) d.get(XwPaths.AUTO_APPROVE);
		// values that describe people are always reviewed by a steward, whatever the threshold says
		final int auto = this.sensitive(pDomain) ? 101 : threshold == null ? 100 : threshold.intValue();
		final String policy = d.getString(XwPaths.POLICY);
		final List<Matcher.Candidate> candidates = this.candidates(reference);
		final Map<String, String> approved = this.approvedElsewhere(reference, pDomain);
		final List<Adaptation> todo = this.rows(XwPaths.APPLICATION_VALUE,
			"./domain='" + pDomain + "' and (./status='Unmapped'" + (pRematch ? " or ./status='Proposed'" : "") + ")");
		final int[] counts = new int[3]; // mapped, proposed, unmapped
		final Date now = new Date();
		this.write(pContext -> {
			for (final Adaptation a : todo)
			{
				final List<Matcher.Hit> hits = Matcher.match(a.getString(XwPaths.SOURCE_CODE), a.getString(XwPaths.SOURCE_LABEL), candidates, approved, policy);
				final ValueContextForUpdate c = pContext.getContext(a.getAdaptationName());
				if (hits.isEmpty())
				{
					c.setValue("Unmapped", XwPaths.STATUS);
					c.setValue(null, XwPaths.PROPOSED_VALUE);
					c.setValue(null, XwPaths.METHOD);
					c.setValue(null, XwPaths.CONFIDENCE);
					c.setValue(null, XwPaths.CANDIDATES);
					counts[2]++;
				}
				else
				{
					final Matcher.Hit top = hits.get(0);
					final String key = XwPaths.valueKey(this.dataset, reference, top.code);
					c.setValue(key, XwPaths.PROPOSED_VALUE);
					c.setValue(top.method, XwPaths.METHOD);
					c.setValue(Integer.valueOf(top.confidence), XwPaths.CONFIDENCE);
					final List<String> others = new ArrayList<String>();
					// other candidates worth a look: 75 and above (letters-in-order guesses only as the best proposal)
					for (int i = 1; i < hits.size() && others.size() < 3; i++)
					{
						if (hits.get(i).confidence >= 75)
						{
							others.add(hits.get(i).code + " (" + hits.get(i).confidence + ")");
						}
					}
					c.setValue(others.isEmpty() ? null : String.join(", ", others), XwPaths.CANDIDATES);
					// two equally good values: a steward chooses
					final boolean tie = hits.size() > 1 && hits.get(1).confidence == top.confidence;
					if (top.confidence >= auto && !tie)
					{
						c.setValue("Mapped", XwPaths.STATUS);
						c.setValue(key, XwPaths.REFERENCE_VALUE_FIELD);
						c.setValue("matching (automatic, " + top.method + ")", XwPaths.APPROVED_BY);
						c.setValue(now, XwPaths.APPROVED_AT);
						counts[0]++;
					}
					else
					{
						c.setValue("Proposed", XwPaths.STATUS);
						counts[1]++;
					}
				}
				pContext.doModifyContent(a, c);
			}
		});
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("examined", todo.size());
		out.put("mappedAutomatically", counts[0]);
		out.put("proposed", counts[1]);
		out.put("unmapped", counts[2]);
		out.put("autoApproveAt", auto);
		return out;
	}

	/**
	 * A steward's decision on one application value: {@code approve} the proposal, {@code map} to a value they choose,
	 * {@code reject} (never to be mapped) or {@code reset} (back to Unmapped, to be matched again).
	 */
	public Map<String, Object> decide(final String pDomain, final String pCode, final String pDecision, final String pValue, final String pNote)
	{
		final Adaptation d = this.applicationDomain(pDomain);
		if (pCode == null || !Crosswalk.APP_CODE.matcher(pCode).matches())
		{
			throw new HubData.Refused(400, "Invalid code");
		}
		if (pNote != null && pNote.length() > 2000)
		{
			throw new HubData.Refused(400, "The note is limited to 2,000 characters");
		}
		final AdaptationTable table = this.table(XwPaths.APPLICATION_VALUE);
		final Adaptation a = table.lookupAdaptationByPrimaryKey(table.computePrimaryKey(new Object[] { pDomain, pCode }));
		if (a == null || this.session.getPermissions().getAdaptationAccessPermission(a).isHidden())
		{
			throw new HubData.Refused(404, pDomain + " has no code " + pCode);
		}
		final String reference = d.getString(XwPaths.PARENT_DOMAIN);
		final String decision = pDecision == null ? "" : pDecision;
		final String target;
		switch (decision)
		{
		case "approve":
			target = a.getString(XwPaths.PROPOSED_VALUE);
			if (target == null)
			{
				throw new HubData.Refused(409, pCode + " has no proposal to approve: map it to a value instead");
			}
			break;
		case "map":
			if (pValue == null || XwPaths.value(this.dataset, reference, pValue) == null)
			{
				throw new HubData.Refused(400, reference + " has no value " + pValue);
			}
			target = XwPaths.valueKey(this.dataset, reference, pValue);
			break;
		case "reject":
		case "reset":
			target = null;
			break;
		default:
			throw new HubData.Refused(400, "decision must be approve, map, reject or reset");
		}
		this.write(pContext -> {
			final ValueContextForUpdate c = pContext.getContext(a.getAdaptationName());
			if (target != null)
			{
				c.setValue("Mapped", XwPaths.STATUS);
				c.setValue(target, XwPaths.REFERENCE_VALUE_FIELD);
				c.setValue(this.session.getUserReference().getUserId(), XwPaths.APPROVED_BY);
				if ("map".equals(decision))
				{
					c.setValue(target, XwPaths.PROPOSED_VALUE);
					c.setValue("manual", XwPaths.METHOD);
					c.setValue(Integer.valueOf(100), XwPaths.CONFIDENCE);
				}
			}
			else
			{
				c.setValue("reject".equals(decision) ? "Rejected" : "Unmapped", XwPaths.STATUS);
				c.setValue(null, XwPaths.REFERENCE_VALUE_FIELD);
				if ("reset".equals(decision))
				{
					c.setValue(null, XwPaths.PROPOSED_VALUE);
					c.setValue(null, XwPaths.METHOD);
					c.setValue(null, XwPaths.CONFIDENCE);
					c.setValue(null, XwPaths.CANDIDATES);
				}
			}
			if (pNote != null && !pNote.trim().isEmpty())
			{
				c.setValue(pNote.trim(), XwPaths.NOTE);
			}
			pContext.doModifyContent(a, c);
		});
		final Adaptation after = table.lookupAdaptationByPrimaryKey(a.getOccurrencePrimaryKey());
		final Map<String, Object> out = this.appValueJson(after == null ? a : after);
		out.put("domain", pDomain);
		out.put("decision", decision);
		return out;
	}

	// ---------------------------------------------------------------- answers for applications

	/**
	 * What a code means. For an application domain: its approved reference value (or its status). For a reference domain:
	 * the value the text stands for, found by the same matching (any code form, name, spelling, abbreviation), nothing
	 * written. With the reference value's response attributes.
	 */
	public Map<String, Object> resolve(final String pDomain, final String pCode)
	{
		final Adaptation d = this.domain(pDomain);
		if (pCode == null || !Crosswalk.APP_CODE.matcher(pCode).matches())
		{
			throw new HubData.Refused(400, "Invalid code");
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("input", pCode);
		String reference;
		String code = null;
		if ("Application".equals(d.getString(XwPaths.KIND)))
		{
			reference = d.getString(XwPaths.PARENT_DOMAIN);
			final AdaptationTable table = this.table(XwPaths.APPLICATION_VALUE);
			final Adaptation a = table.lookupAdaptationByPrimaryKey(table.computePrimaryKey(new Object[] { pDomain, pCode }));
			if (a == null)
			{
				out.put("status", "Unknown");
				out.put("message", pDomain + " has never sent " + pCode + ": load it to have it matched and reviewed");
				return out;
			}
			out.put("status", a.getString(XwPaths.STATUS));
			if ("Mapped".equals(a.getString(XwPaths.STATUS)))
			{
				code = XwPaths.codeOf(this.dataset, a.getString(XwPaths.REFERENCE_VALUE_FIELD));
				out.put("method", a.getString(XwPaths.METHOD));
				out.put("approvedBy", a.getString(XwPaths.APPROVED_BY));
			}
			else if ("Proposed".equals(a.getString(XwPaths.STATUS)))
			{
				out.put("proposed", XwPaths.codeOf(this.dataset, a.getString(XwPaths.PROPOSED_VALUE)));
				out.put("confidence", a.get(XwPaths.CONFIDENCE));
			}
		}
		else
		{
			reference = pDomain;
			final List<Matcher.Hit> hits = Matcher.match(pCode, pCode, this.candidates(reference), this.approvedElsewhere(reference, null), d.getString(XwPaths.POLICY));
			if (hits.isEmpty())
			{
				out.put("status", "Unknown");
				out.put("message", "No value of " + pDomain + " matches " + pCode);
				return out;
			}
			code = hits.get(0).code;
			out.put("status", hits.get(0).confidence >= 97 ? "Exact" : "Probable");
			out.put("method", hits.get(0).method);
			out.put("confidence", Integer.valueOf(hits.get(0).confidence));
			if (hits.size() > 1)
			{
				final List<String> others = new ArrayList<String>();
				for (int i = 1; i < hits.size() && i < 4; i++)
				{
					others.add(hits.get(i).toString());
				}
				out.put("alternatives", others);
			}
		}
		out.put("referenceDomain", reference);
		if (code != null)
		{
			final Adaptation v = XwPaths.value(this.dataset, reference, code);
			out.put("code", code);
			if (v != null)
			{
				out.put("label", this.labelOf(reference, v));
				out.put("labels", this.labelsOf(reference, v));
				out.put("golden", v.get(XwPaths.GOLDEN));
				out.put("retired", Boolean.valueOf(Crosswalk.retired(v)));
				out.put("attributes", this.attributes(reference, v));
			}
		}
		return out;
	}

	/** One application's code in another application's terms (or in the reference list's, when {@code pTo} is the reference domain). */
	public Map<String, Object> translate(final String pFrom, final String pCode, final String pTo)
	{
		final Map<String, Object> from = this.resolve(pFrom, pCode);
		final Adaptation to = this.domain(pTo);
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("from", pFrom);
		out.put("code", pCode);
		out.put("to", pTo);
		final String reference = (String) from.get("referenceDomain");
		final String value = (String) from.get("code");
		out.put("referenceDomain", reference);
		out.put("referenceCode", value);
		out.put("referenceLabel", from.get("label"));
		if (value == null)
		{
			out.put("status", "Unresolved");
			out.put("message", pFrom + " " + pCode + " is " + String.valueOf(from.get("status")).toLowerCase(Locale.ROOT) + ": nothing to translate yet");
			return out;
		}
		final String toReference = "Reference".equals(to.getString(XwPaths.KIND)) ? pTo : to.getString(XwPaths.PARENT_DOMAIN);
		if (!String.valueOf(reference).equals(toReference))
		{
			throw new HubData.Refused(400, pFrom + " and " + pTo + " do not share a reference domain (" + reference + ", " + toReference + ")");
		}
		if ("Reference".equals(to.getString(XwPaths.KIND)))
		{
			out.put("status", "Translated");
			out.put("result", value);
			return out;
		}
		final List<String> codes = new ArrayList<String>();
		final String key = XwPaths.valueKey(this.dataset, reference, value);
		for (final Adaptation a : this.rows(XwPaths.APPLICATION_VALUE, "./domain='" + pTo + "' and ./status='Mapped'"))
		{
			if (key.equals(a.getString(XwPaths.REFERENCE_VALUE_FIELD)))
			{
				codes.add(a.getString(XwPaths.SOURCE_CODE));
			}
		}
		out.put("status", codes.isEmpty() ? "NoEquivalent" : "Translated");
		out.put("result", codes.isEmpty() ? null : codes.get(0));
		if (codes.size() > 1)
		{
			out.put("allCodes", codes);
		}
		if (codes.isEmpty())
		{
			out.put("message", pTo + " has no approved code for " + value + " yet");
		}
		return out;
	}

	/** Where a reference value comes from and goes to: hub record, applications and their codes, connector mappings both ways. */
	public Map<String, Object> lineage(final String pReference, final String pCode)
	{
		final Adaptation d = this.domain(pReference);
		if (!"Reference".equals(d.getString(XwPaths.KIND)))
		{
			throw new HubData.Refused(400, pReference + " is an application domain; ask for the lineage of its reference value");
		}
		final Adaptation v = XwPaths.value(this.dataset, pReference, pCode);
		if (v == null)
		{
			throw new HubData.Refused(404, pReference + " has no value " + pCode);
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pReference);
		out.put("domainLabel", d.getString(XwPaths.LABEL));
		out.put("standard", d.getString(XwPaths.STANDARD));
		out.put("value", this.valueJson(v));
		out.put("attributes", this.attributes(pReference, v));
		if (d.getString(XwPaths.HUB_TABLE) != null)
		{
			final Map<String, Object> hubSource = new LinkedHashMap<String, Object>();
			hubSource.put("table", d.getString(XwPaths.HUB_TABLE));
			hubSource.put("key", v.getString(XwPaths.HUB_KEY));
			try
			{
				final Adaptation h = this.hub.record(this.hub.table(d.getString(XwPaths.HUB_TABLE)), v.getString(XwPaths.HUB_KEY));
				final Object source = h.getSchemaNode().getNode(Path.parse("./Stewardship/source")) == null ? null : h.get(Path.parse("./Stewardship/source"));
				hubSource.put("label", h.getLabelOrName(this.locale));
				hubSource.put("source", source == null ? null : String.valueOf(source));
			}
			catch (final RuntimeException ex)
			{
				hubSource.put("label", null);
			}
			out.put("hub", hubSource);
		}
		final String key = XwPaths.valueKey(this.dataset, pReference, pCode);
		final List<Map<String, Object>> apps = new ArrayList<Map<String, Object>>();
		for (final Adaptation ad : this.rows(XwPaths.DOMAIN, "./parentDomain='" + pReference + "'"))
		{
			final Map<String, Object> app = this.domainJson(ad);
			final List<Map<String, Object>> codes = new ArrayList<Map<String, Object>>();
			for (final Adaptation a : this.rows(XwPaths.APPLICATION_VALUE, "./domain='" + ad.getString(XwPaths.ID) + "'"))
			{
				if (key.equals(a.getString(XwPaths.REFERENCE_VALUE_FIELD)) || key.equals(a.getString(XwPaths.PROPOSED_VALUE)) && !"Rejected".equals(a.getString(XwPaths.STATUS)))
				{
					codes.add(this.appValueJson(a));
				}
			}
			app.put("codes", codes);
			apps.add(app);
		}
		out.put("applications", apps);
		return out;
	}

	/**
	 * The catalog's pipeline gate before reference data leaves the hub: the gate of the hub table the reference domain is
	 * synchronised from (or of the crosswalk's reference values for a domain of its own). BLOCK refuses (409); WARN goes on
	 * with the reasons in the answer; no catalog, no gate.
	 */
	private void gate(final String pReference, final Map<String, Object> pOut)
	{
		final Adaptation d = pReference == null ? null : XwPaths.domain(this.dataset, pReference);
		final String table = d == null || d.getString(XwPaths.HUB_TABLE) == null ? XwPaths.REFERENCE_VALUE : d.getString(XwPaths.HUB_TABLE);
		final Map<String, Object> gate = CatalogLinks.gate(this.dataset.getHome().getRepository(), this.hub, table);
		pOut.put("gate", gate);
		if ("BLOCK".equals(gate.get("verdict")))
		{
			throw new HubData.Refused(409, "The data quality gate of " + table + " blocks it: " + String.join("; ", com.on.ebx.refdata.core.MiniJson.array(gate.get("reasons")).stream().map(String::valueOf).toArray(String[]::new)));
		}
	}

	/** The values of a reference domain as they are distributed: golden first, with labels, synonyms, origin, status and attributes. */
	public Map<String, Object> listing(final String pReference, final boolean pIncludeRetired)
	{
		final Adaptation d = this.domain(pReference);
		if (!"Reference".equals(d.getString(XwPaths.KIND)))
		{
			throw new HubData.Refused(400, pReference + " is an application domain: distribute its reference domain " + d.getString(XwPaths.PARENT_DOMAIN)
				+ ", or publish this application's crosswalk");
		}
		if (this.sensitive(pReference))
		{
			throw new HubData.Refused(403, pReference + " describes people: it is distributed from EBX by its stewards only");
		}
		final List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
		for (final Adaptation v : this.rows(XwPaths.REFERENCE_VALUE, "./domain='" + pReference + "'"))
		{
			final boolean retired = Crosswalk.retired(v);
			if (retired && !pIncludeRetired)
			{
				continue;
			}
			final Map<String, Object> m = new LinkedHashMap<String, Object>();
			m.put("code", v.getString(XwPaths.CODE));
			m.put("label", this.labelOf(pReference, v));
			m.put("labels", this.labelsOf(pReference, v));
			m.put("parent", v.getString(XwPaths.PARENT_CODE));
			m.put("synonyms", v.getString(XwPaths.SYNONYMS));
			m.put("origin", v.getString(XwPaths.ORIGIN) == null ? (v.getString(XwPaths.HUB_KEY) == null ? "Local" : "Global") : v.getString(XwPaths.ORIGIN));
			m.put("golden", Boolean.valueOf(!Boolean.FALSE.equals(v.get(XwPaths.GOLDEN))));
			m.put("status", retired ? "Retired" : "Active");
			m.putAll(this.attributes(pReference, v));
			rows.add(m);
		}
		rows.sort((a, b) -> Boolean.compare(Boolean.TRUE.equals(b.get("golden")), Boolean.TRUE.equals(a.get("golden"))));
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pReference);
		out.put("label", d.getString(XwPaths.LABEL));
		out.put("scope", CrosswalkTrigger.effectiveScope(d));
		out.put("standard", d.getString(XwPaths.STANDARD));
		out.put("publisher", d.getString(XwPaths.PUBLISHER));
		out.put("count", rows.size());
		out.put("rows", rows);
		return out;
	}

	/**
	 * Distributes a reference list to any target: any connector of the connector accelerator and one of its write
	 * operations (a database table, a file drop, a SaaS API, another EBX), with the caller's permissions. Checked by the
	 * catalog's quality gate first; {@code pDryRun} only builds the document.
	 */
	public Map<String, Object> distribute(final String pReference, final String pConnector, final String pOperation, final boolean pIncludeRetired,
		final boolean pDryRun)
	{
		final Pattern id = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.\\-]{0,127}");
		if (pConnector == null || !id.matcher(pConnector).matches() || pOperation == null || !id.matcher(pOperation).matches())
		{
			throw new HubData.Refused(400, "Name the target: connector and operation (a write operation of that connector)");
		}
		final String licence = Subscriptions.mayDistribute(this.domain(pReference), pConnector);
		if (licence != null)
		{
			throw new HubData.Refused(403, licence);
		}
		final Map<String, Object> document = this.listing(pReference, pIncludeRetired);
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pReference);
		out.put("connector", pConnector);
		out.put("operation", pOperation);
		out.put("rows", document.get("count"));
		out.put("dryRun", Boolean.valueOf(pDryRun));
		this.gate(pReference, out);
		if (pDryRun)
		{
			out.put("document", document.get("rows"));
			return out;
		}
		if (!ConnectorsBridge.available())
		{
			throw new HubData.Refused(503, "The connector accelerator is not started on this server");
		}
		final Map<String, Object> args = new LinkedHashMap<String, Object>();
		args.put("connector", pConnector);
		args.put("operation", pOperation);
		args.put("allowWrite", Boolean.TRUE);
		final Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("domain", pReference);
		body.put("scope", document.get("scope"));
		body.put("rows", document.get("rows"));
		args.put("document", com.on.ebx.refdata.core.JsonOut.write(body));
		try
		{
			out.put("result", ConnectorsBridge.call(this.session, "connectors_call", args));
		}
		catch (final java.io.IOException ex)
		{
			throw new HubData.Refused(502, pConnector + " refused the list: " + ex.getMessage());
		}
		return out;
	}

	/** The approved crosswalk of one application: what it sends, what it means, with the response attributes. */
	public Map<String, Object> export(final String pDomain)
	{
		final Adaptation d = this.applicationDomain(pDomain);
		final String reference = d.getString(XwPaths.PARENT_DOMAIN);
		final List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
		for (final Adaptation a : this.rows(XwPaths.APPLICATION_VALUE, "./domain='" + pDomain + "' and ./status='Mapped'"))
		{
			final String code = XwPaths.codeOf(this.dataset, a.getString(XwPaths.REFERENCE_VALUE_FIELD));
			final Adaptation v = XwPaths.value(this.dataset, reference, code);
			final Map<String, Object> m = new LinkedHashMap<String, Object>();
			m.put("applicationCode", a.getString(XwPaths.SOURCE_CODE));
			m.put("applicationLabel", a.getString(XwPaths.SOURCE_LABEL));
			m.put("referenceCode", code);
			m.put("referenceLabel", v == null ? null : this.labelOf(reference, v));
			if (v != null)
			{
				m.put("referenceLabels", this.labelsOf(reference, v));
				m.putAll(this.attributes(reference, v));
			}
			rows.add(m);
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("application", d.getString(XwPaths.APPLICATION));
		out.put("referenceDomain", reference);
		out.put("count", rows.size());
		out.put("rows", rows);
		return out;
	}

	/**
	 * Publishes the approved crosswalk back to the application: the export, sent by the write operation named as the
	 * domain's outbound mapping on the application's connector ({@code connectors_call}); {@code pDryRun} only builds it.
	 */
	public Map<String, Object> publish(final String pDomain, final boolean pDryRun)
	{
		final Adaptation d = this.applicationDomain(pDomain);
		final Adaptation reference = d.getString(XwPaths.PARENT_DOMAIN) == null ? null : XwPaths.domain(this.dataset, d.getString(XwPaths.PARENT_DOMAIN));
		final String licence = reference == null ? null : Subscriptions.mayDistribute(reference, d.getString(XwPaths.APPLICATION));
		if (licence != null && !pDryRun)
		{
			throw new HubData.Refused(403, licence);
		}
		final Map<String, Object> document = this.export(pDomain);
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("application", d.getString(XwPaths.APPLICATION));
		out.put("operation", d.getString(XwPaths.OUTBOUND));
		out.put("rows", document.get("count"));
		out.put("dryRun", Boolean.valueOf(pDryRun));
		if (pDryRun)
		{
			out.put("document", document.get("rows"));
			return out;
		}
		if (d.getString(XwPaths.OUTBOUND) == null)
		{
			throw new HubData.Refused(400, pDomain + " has no outbound mapping: name the write operation of " + d.getString(XwPaths.APPLICATION) + "'s connector");
		}
		if (!ConnectorsBridge.available())
		{
			throw new HubData.Refused(503, "The connector accelerator is not started on this server");
		}
		this.gate(d.getString(XwPaths.PARENT_DOMAIN), out);
		final Map<String, Object> args = new LinkedHashMap<String, Object>();
		args.put("connector", d.getString(XwPaths.APPLICATION));
		args.put("operation", d.getString(XwPaths.OUTBOUND));
		args.put("allowWrite", Boolean.TRUE);
		final Map<String, Object> body = new LinkedHashMap<String, Object>();
		body.put("rows", document.get("rows"));
		args.put("document", com.on.ebx.refdata.core.JsonOut.write(body));
		try
		{
			out.put("connector", ConnectorsBridge.call(this.session, "connectors_call", args));
		}
		catch (final java.io.IOException ex)
		{
			throw new HubData.Refused(502, d.getString(XwPaths.APPLICATION) + " refused the crosswalk: " + ex.getMessage());
		}
		return out;
	}

	/** The review queue: proposals waiting for a steward (most confident first), then the codes matching found nothing for. */
	public Map<String, Object> queue(final String pDomain, final int pLimit)
	{
		final int limit = pLimit <= 0 || pLimit > 500 ? 100 : pLimit;
		final String scope = pDomain == null || pDomain.isEmpty() ? "" : "./domain='" + Crosswalk.id(pDomain, "domain") + "' and ";
		final List<Map<String, Object>> items = new ArrayList<Map<String, Object>>();
		int total = 0;
		for (final String status : new String[] { "Proposed", "Unmapped" })
		{
			final Request request = this.table(XwPaths.APPLICATION_VALUE).createRequest();
			request.setSession(this.session);
			request.setXPathFilter(scope + "./status='" + status + "'");
			request.setSortCriteria(new com.onwbp.adaptation.RequestSortCriteria().add(XwPaths.CONFIDENCE, false).add(XwPaths.DOMAIN_FIELD).add(XwPaths.SOURCE_CODE));
			final RequestResult result = request.execute();
			try
			{
				total += result.getSize();
				for (Adaptation a = result.nextAdaptation(); a != null && items.size() < limit; a = result.nextAdaptation())
				{
					final Map<String, Object> m = this.appValueJson(a);
					m.put("domain", a.getString(XwPaths.DOMAIN_FIELD));
					items.add(m);
				}
			}
			finally
			{
				result.close();
			}
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("total", total);
		out.put("items", items);
		return out;
	}

	// ------------------------------------------------------------------ 1.7: new values with generated codes, hierarchies

	static final Pattern LABEL_TEXT = Pattern.compile("[^<>\\p{Cntrl}]{1,200}");

	/**
	 * Adds one value to a Local or Hybrid reference domain (origin Local). Without a code, the domain's code pattern
	 * gives the next one (SEG-0007). Stewards in the master; anybody in a change request dataspace (the trigger decides).
	 */
	public Map<String, Object> addValue(final String pDomain, final String pCode, final String pLabel, final String pParent, final String pSynonyms)
	{
		final Adaptation d = this.domain(pDomain);
		if (!"Reference".equals(d.getString(XwPaths.KIND)))
		{
			throw new HubData.Refused(400, pDomain + " is an application domain: its codes come from the application");
		}
		final String scope = CrosswalkTrigger.effectiveScope(d);
		if ("Global".equals(scope))
		{
			throw new HubData.Refused(409, pDomain + " is Global: its values come from " + (d.getString(XwPaths.PUBLISHER) == null ? "its publisher" : d.getString(XwPaths.PUBLISHER)));
		}
		if ("Linked".equals(d.getString(XwPaths.SOURCE)))
		{
			throw new HubData.Refused(409, pDomain + " is kept in " + d.getString(XwPaths.SOURCE_DATASET) + ": add the value there, then Sync the domain");
		}
		if (pLabel == null || !Crosswalk.LABEL_TEXT.matcher(pLabel.trim()).matches())
		{
			throw new HubData.Refused(400, "label: 1 to 200 characters, no < >");
		}
		if (pCode != null && !Registrations.VALUE_CODE.matcher(pCode.trim()).matches())
		{
			throw new HubData.Refused(400, "code: 1 to 128 characters, no quotes, | or < >");
		}
		final String pattern = d.getString(XwPaths.CODE_PATTERN);
		if (pCode == null && pattern == null)
		{
			throw new HubData.Refused(400, pDomain + " has no code pattern: give the code, or set a pattern on the domain (e.g. SEG-{0000})");
		}
		if (pParent != null && XwPaths.value(this.dataset, pDomain, pParent.trim()) == null)
		{
			throw new HubData.Refused(400, "parentCode: " + pDomain + " has no value " + pParent);
		}
		final String language = d.getString(XwPaths.LANGUAGES) == null ? "en" : d.getString(XwPaths.LANGUAGES).replace(" ", "").split(",")[0];
		final String[] created = new String[1];
		this.write(pContext -> {
			String code = pCode == null ? null : pCode.trim();
			if (code == null)
			{
				final Object next = d.get(XwPaths.CODE_NEXT);
				long n = next instanceof Number ? ((Number) next).longValue() : 1L;
				for (int i = 0; i < 100000 && XwPaths.value(this.dataset, pDomain, CodePattern.format(pattern, n)) != null; i++)
				{
					n++;
				}
				code = CodePattern.format(pattern, n);
				final ValueContextForUpdate dc = pContext.getContext(d.getAdaptationName());
				dc.setValue(Integer.valueOf((int) Math.min(Integer.MAX_VALUE, n + 1)), XwPaths.CODE_NEXT);
				pContext.doModifyContent(d, dc);
			}
			else if (XwPaths.value(this.dataset, pDomain, code) != null)
			{
				throw OperationException.createError(pDomain + " already has a value " + code);
			}
			final AdaptationTable values = this.table(XwPaths.REFERENCE_VALUE);
			final ValueContextForUpdate c = pContext.getContextForNewOccurrence(values);
			c.setValue(pDomain, XwPaths.DOMAIN_FIELD);
			c.setValue(code, XwPaths.CODE);
			c.setValue(pLabel.trim(), XwPaths.LABEL);
			c.setValue(language, XwPaths.LANGUAGE);
			c.setValue(pParent == null ? null : pParent.trim(), XwPaths.PARENT_CODE);
			c.setValue(pSynonyms == null || pSynonyms.trim().isEmpty() ? null : pSynonyms.trim().replace(',', '|'), XwPaths.SYNONYMS);
			c.setValue("Local", XwPaths.ORIGIN);
			final com.onwbp.adaptation.Request siblings = values.createRequest();
			siblings.setXPathFilter(XwPaths.DOMAIN_FIELD.format() + "=" + com.on.ebx.refdata.core.Checks.literal(pDomain));
			final com.onwbp.adaptation.RequestResult all = siblings.execute();
			try
			{
				c.setValue(Integer.valueOf(all.getSize() + 1), XwPaths.ORDER);
			}
			finally
			{
				all.close();
			}
			pContext.doCreateOccurrence(c, values);
			created[0] = code;
		});
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("code", created[0]);
		out.put("generated", Boolean.valueOf(pCode == null));
		out.put("label", pLabel.trim());
		out.put("parentCode", pParent);
		return out;
	}

	/**
	 * A hierarchy of a reference domain as a list of nodes {code, label, parent, order, status, grouping}: the default one
	 * (each value's Parent) or an alternative one (Crosswalk: hierarchies). {@code pAt}: the name of a snapshot of the
	 * hub's dataspace, to see the hierarchy as it was then.
	 */
	public Map<String, Object> hierarchy(final String pDomain, final String pHierarchy, final String pAt)
	{
		this.domain(pDomain);
		Adaptation source = this.dataset;
		if (pAt != null)
		{
			if (!pAt.matches("[A-Za-z0-9_.\\-]{1,128}"))
			{
				throw new HubData.Refused(400, "at: the name of a snapshot");
			}
			final com.onwbp.adaptation.AdaptationHome version = this.dataset.getHome().getRepository()
				.lookupHome(com.orchestranetworks.instance.HomeKey.forVersionName(pAt));
			source = version == null ? null : version.findAdaptationOrNull(this.dataset.getAdaptationName());
			if (source == null || this.session.getPermissions().getHomeAccessPermission(version).isHidden())
			{
				throw new HubData.Refused(404, "No snapshot " + pAt + " of this hub");
			}
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("hierarchy", pHierarchy == null ? "default" : pHierarchy);
		out.put("at", pAt);
		final List<Map<String, Object>> nodes = new ArrayList<Map<String, Object>>();
		final Map<String, String> labels = new HashMap<String, String>();
		for (final Adaptation v : Crosswalk.read(source, XwPaths.REFERENCE_VALUE, "./domain='" + pDomain + "'", this.session))
		{
			labels.put(v.getString(XwPaths.CODE), v.getString(XwPaths.LABEL));
			if (pHierarchy == null)
			{
				final Map<String, Object> n = new LinkedHashMap<String, Object>();
				n.put("code", v.getString(XwPaths.CODE));
				n.put("label", v.getString(XwPaths.LABEL));
				n.put("parent", v.getString(XwPaths.PARENT_CODE));
				n.put("order", v.get(XwPaths.ORDER));
				n.put("status", Crosswalk.retired(v) ? "Retired" : "Active");
				nodes.add(n);
			}
		}
		if (pHierarchy != null)
		{
			if (source.getSchemaNode().getNode(XwPaths.table(XwPaths.HIERARCHY)) == null)
			{
				throw new HubData.Refused(404, "This hub's data model has no alternative hierarchies (release 1.7)");
			}
			final AdaptationTable ht = source.getTable(XwPaths.table(XwPaths.HIERARCHY));
			final Adaptation h = ht.lookupAdaptationByPrimaryKey(ht.computePrimaryKey(new Object[] { pDomain, Crosswalk.id(pHierarchy, "hierarchy") }));
			if (h == null)
			{
				throw new HubData.Refused(404, pDomain + " has no hierarchy " + pHierarchy);
			}
			out.put("label", h.getString(XwPaths.LABEL));
			for (final Adaptation r : Crosswalk.read(source, XwPaths.HIERARCHY_NODE, "./domain='" + pDomain + "' and ./hierarchy='" + pHierarchy + "'", this.session))
			{
				final Map<String, Object> n = new LinkedHashMap<String, Object>();
				final String code = r.getString(XwPaths.CODE);
				final boolean grouping = !labels.containsKey(code);
				n.put("code", code);
				n.put("label", grouping ? r.getString(XwPaths.LABEL) : labels.get(code));
				n.put("parent", r.getString(XwPaths.PARENT_CODE));
				n.put("order", r.get(XwPaths.ORDER));
				n.put("grouping", Boolean.valueOf(grouping));
				nodes.add(n);
			}
		}
		final List<Object> alternatives = new ArrayList<Object>();
		if (source.getSchemaNode().getNode(XwPaths.table(XwPaths.HIERARCHY)) != null)
		{
			for (final Adaptation h : Crosswalk.read(source, XwPaths.HIERARCHY, "./domain='" + pDomain + "'", this.session))
			{
				final Map<String, Object> a = new LinkedHashMap<String, Object>();
				a.put("id", h.getString(XwPaths.ID));
				a.put("label", h.getString(XwPaths.LABEL));
				alternatives.add(a);
			}
		}
		out.put("hierarchies", alternatives);
		out.put("nodes", nodes);
		return out;
	}

	static List<Adaptation> read(final Adaptation pDataset, final String pTable, final String pXPath, final Session pSession)
	{
		final Request request = pDataset.getTable(XwPaths.table(pTable)).createRequest();
		request.setSession(pSession);
		request.setXPathFilter(pXPath);
		final List<Adaptation> out = new ArrayList<Adaptation>();
		final RequestResult result = request.execute();
		try
		{
			for (Adaptation r = result.nextAdaptation(); r != null; r = result.nextAdaptation())
			{
				out.add(r);
			}
		}
		finally
		{
			result.close();
		}
		return out;
	}

	/** Creates an alternative hierarchy of a reference domain (stewards in the master). */
	public Map<String, Object> createHierarchy(final String pDomain, final String pId, final String pLabel, final String pDescription)
	{
		this.domain(pDomain);
		final String id = Crosswalk.id(pId, "hierarchy id");
		if (pLabel == null || !Crosswalk.LABEL_TEXT.matcher(pLabel.trim()).matches())
		{
			throw new HubData.Refused(400, "label: 1 to 200 characters, no < >");
		}
		final AdaptationTable ht = this.table(XwPaths.HIERARCHY);
		if (ht.lookupAdaptationByPrimaryKey(ht.computePrimaryKey(new Object[] { pDomain, id })) != null)
		{
			throw new HubData.Refused(409, pDomain + " already has a hierarchy " + id);
		}
		this.write(pContext -> {
			final ValueContextForUpdate c = pContext.getContextForNewOccurrence(ht);
			c.setValue(pDomain, XwPaths.DOMAIN_FIELD);
			c.setValue(id, XwPaths.ID);
			c.setValue(pLabel.trim(), XwPaths.LABEL);
			c.setValue(pDescription == null ? null : Registrations.cut4000(pDescription), XwPaths.DESCRIPTION);
			pContext.doCreateOccurrence(c, ht);
		});
		return this.hierarchy(pDomain, id, null);
	}

	/**
	 * Moves a node: in the default hierarchy, sets the value's Parent; in an alternative one, places the value or a
	 * grouping node (a code that is not a value, with its label) under its new parent. Empty parent: top level.
	 */
	public Map<String, Object> move(final String pDomain, final String pHierarchy, final String pCode, final String pParent, final String pLabel,
		final Integer pOrder)
	{
		this.domain(pDomain);
		if (pCode == null || !Registrations.VALUE_CODE.matcher(pCode).matches() || pParent != null && !Registrations.VALUE_CODE.matcher(pParent).matches())
		{
			throw new HubData.Refused(400, "code and parent: 1 to 128 characters, no quotes, | or < >");
		}
		if (pHierarchy == null)
		{
			final Adaptation v = XwPaths.value(this.dataset, pDomain, pCode);
			if (v == null)
			{
				throw new HubData.Refused(404, pDomain + " has no value " + pCode);
			}
			this.write(pContext -> {
				final ValueContextForUpdate c = pContext.getContext(v.getAdaptationName());
				c.setValue(pParent, XwPaths.PARENT_CODE);
				if (pOrder != null)
				{
					c.setValue(pOrder, XwPaths.ORDER);
				}
				pContext.doModifyContent(v, c);
			});
		}
		else
		{
			final String h = Crosswalk.id(pHierarchy, "hierarchy");
			final AdaptationTable nt = this.table(XwPaths.HIERARCHY_NODE);
			final Adaptation existing = nt.lookupAdaptationByPrimaryKey(nt.computePrimaryKey(new Object[] { pDomain, h, pCode }));
			if (pLabel != null && !Crosswalk.LABEL_TEXT.matcher(pLabel.trim()).matches())
			{
				throw new HubData.Refused(400, "label: 1 to 200 characters, no < >");
			}
			this.write(pContext -> {
				final ValueContextForUpdate c = existing == null ? pContext.getContextForNewOccurrence(nt) : pContext.getContext(existing.getAdaptationName());
				if (existing == null)
				{
					c.setValue(pDomain, XwPaths.DOMAIN_FIELD);
					c.setValue(h, XwPaths.HIERARCHY_FIELD);
					c.setValue(pCode, XwPaths.CODE);
				}
				c.setValue(pParent, XwPaths.PARENT_CODE);
				if (pLabel != null)
				{
					c.setValue(pLabel.trim(), XwPaths.LABEL);
				}
				if (pOrder != null)
				{
					c.setValue(pOrder, XwPaths.ORDER);
				}
				if (existing == null)
				{
					pContext.doCreateOccurrence(c, nt);
				}
				else
				{
					pContext.doModifyContent(existing, c);
				}
			});
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pDomain);
		out.put("hierarchy", pHierarchy == null ? "default" : pHierarchy);
		out.put("code", pCode);
		out.put("parent", pParent);
		return out;
	}

	static long time(final Object pDate)
	{
		return pDate instanceof Date ? ((Date) pDate).getTime() : 0L;
	}

	/** The snapshots of the hub's dataspace (point-in-time views of the hierarchies and lists), newest first. */
	public List<Map<String, Object>> snapshots()
	{
		final List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
		for (final Object o : this.dataset.getHome().getVersionChildren())
		{
			final com.onwbp.adaptation.AdaptationHome v = (com.onwbp.adaptation.AdaptationHome) o;
			if (v.isTechnicalVersion() || !v.isOpen() || this.session.getPermissions().getHomeAccessPermission(v).isHidden())
			{
				continue;
			}
			final Map<String, Object> m = new LinkedHashMap<String, Object>();
			m.put("name", v.getKey().getName());
			m.put("label", v.getLabelOrName(this.locale));
			m.put("created", v.getCreationDate());
			out.add(m);
		}
		out.sort((a, b) -> Long.compare(Crosswalk.time(b.get("created")), Crosswalk.time(a.get("created"))));
		return out;
	}
}
