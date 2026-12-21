package com.on.ebx.refdata.crosswalk;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.on.ebx.refdata.core.Checks;
import com.on.ebx.refdata.core.HubData;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Publishes the hub's reference lists as taxonomies in the Ontology module (dataset {@code ReferenceOntologies}): each
 * reference domain becomes a concept scheme {@code rh_<domain>} with a top concept for the list and one concept per
 * value (code as notation, English and French preferred labels, parent as broader concept, synonyms and the labels of
 * other languages as alternative labels). The hub keeps the codes; the ontology adds meaning, links and RDF export.
 *
 * <p>
 * One-way and idempotent: only changed fields are written, nothing is deleted (a value that left the hub keeps its
 * concept, marked in its source). Everything is read and written with the caller's session, so the caller needs read
 * access to the hub and write access to the ontology tables. Concepts are classes because the ontology accepts only a
 * class as a broader concept.
 * </p>
 */
public final class TaxonomySync
{
	static final String PREFIX = "rh.";
	static final String SCHEME_PREFIX = "rh_";
	static final String SOURCE = "Reference Data Hub";
	static final String DEFAULT_DATASPACE = System.getProperty("ebx.refdata.taxonomy.dataspace", "AccelOntologies");
	static final String DEFAULT_DATASET = System.getProperty("ebx.refdata.taxonomy.dataset", "ReferenceOntologies");
	static final String NAMESPACE = System.getProperty("ebx.refdata.taxonomy.namespace", "https://example.org/onebx/refhub/");

	static final Path ID = Path.parse("./id"), SCHEME = Path.parse("./scheme"), KIND = Path.parse("./kind"), BROADER = Path.parse("./broader"),
		NOTATION = Path.parse("./notation"), PREF_EN = Path.parse("./prefLabelEn"), PREF_FR = Path.parse("./prefLabelFr"),
		DEFINITION = Path.parse("./definition"), SOURCE_FIELD = Path.parse("./source"), TITLE = Path.parse("./title"), NS = Path.parse("./namespace"),
		VERSION = Path.parse("./version"), DESCRIPTION = Path.parse("./description"), CONCEPT = Path.parse("./concept"), LOCALE = Path.parse("./locale"),
		LABEL_TYPE = Path.parse("./labelType"), TEXT = Path.parse("./text");

	private TaxonomySync()
	{
	}

	/** Where the taxonomies go and which hub lists already have one. */
	public static Map<String, Object> status(final Repository pRepository, final Session pSession, final HubData pHub, final String pDataspace,
		final String pDataset)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		final String ds = pDataspace == null || pDataspace.isEmpty() ? TaxonomySync.DEFAULT_DATASPACE : pDataspace;
		final String dset = pDataset == null || pDataset.isEmpty() ? TaxonomySync.DEFAULT_DATASET : pDataset;
		out.put("dataspace", ds);
		out.put("dataset", dset);
		final Adaptation onto;
		try
		{
			onto = TaxonomySync.ontology(pRepository, pSession, ds, dset);
		}
		catch (final HubData.Refused ex)
		{
			out.put("available", Boolean.FALSE);
			out.put("reason", ex.getMessage());
			return out;
		}
		out.put("available", Boolean.TRUE);
		final Map<String, Integer> perScheme = new HashMap<String, Integer>();
		TaxonomySync.each(onto.getTable(Path.parse("/root/Concept")), "starts-with(./id," + Checks.literal(TaxonomySync.PREFIX) + ")", pSession, c -> {
			final String scheme = c.getString(TaxonomySync.SCHEME);
			perScheme.merge(scheme == null ? "" : scheme, Integer.valueOf(1), Integer::sum);
		});
		final List<Map<String, Object>> lists = new ArrayList<Map<String, Object>>();
		for (final Adaptation d : CatalogLinks.referenceDomains(pHub.dataset()))
		{
			final String id = d.getString(XwPaths.ID);
			final Map<String, Object> m = new LinkedHashMap<String, Object>();
			m.put("domain", id);
			m.put("label", d.getString(XwPaths.LABEL));
			m.put("scheme", TaxonomySync.schemeId(id));
			m.put("concepts", perScheme.getOrDefault(TaxonomySync.schemeId(id), Integer.valueOf(0)));
			lists.add(m);
		}
		out.put("lists", lists);
		return out;
	}

	/**
	 * Builds (or, with {@code pDryRun}, only counts) the taxonomies of the given domains (all reference domains when the
	 * list is empty). Answers per list what was created, changed and marked.
	 */
	public static Map<String, Object> sync(final Repository pRepository, final Session pSession, final HubData pHub, final Locale pLocale,
		final List<String> pDomains, final String pDataspace, final String pDataset, final boolean pDryRun)
	{
		final String ds = pDataspace == null || pDataspace.isEmpty() ? TaxonomySync.DEFAULT_DATASPACE : pDataspace;
		final String dset = pDataset == null || pDataset.isEmpty() ? TaxonomySync.DEFAULT_DATASET : pDataset;
		final Adaptation onto = TaxonomySync.ontology(pRepository, pSession, ds, dset);
		final Crosswalk crosswalk = new Crosswalk(pHub, pLocale);
		final List<Adaptation> domains = new ArrayList<Adaptation>();
		for (final Adaptation d : CatalogLinks.referenceDomains(pHub.dataset()))
		{
			if (pDomains == null || pDomains.isEmpty() || pDomains.contains(d.getString(XwPaths.ID)))
			{
				domains.add(d);
			}
		}
		if (pDomains != null)
		{
			for (final String wanted : pDomains)
			{
				if (domains.stream().noneMatch(d -> wanted.equals(d.getString(XwPaths.ID))))
				{
					throw new HubData.Refused(404, "No reference domain " + wanted + " in the hub");
				}
			}
		}
		final List<Map<String, Object>> lists = new ArrayList<Map<String, Object>>();
		final int[] totals = new int[6];
		for (final Adaptation d : domains)
		{
			final Plan plan = TaxonomySync.plan(d, crosswalk.values(d.getString(XwPaths.ID), null));
			final Map<String, Object> report = TaxonomySync.apply(onto, pSession, plan, pDryRun);
			lists.add(report);
			final String[] keys = { "conceptsCreated", "conceptsChanged", "conceptsMarkedRemoved", "labelsAdded", "labelsRemoved", "concepts" };
			for (int i = 0; i < keys.length; i++)
			{
				totals[i] += ((Integer) report.get(keys[i])).intValue();
			}
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("dryRun", Boolean.valueOf(pDryRun));
		out.put("dataspace", ds);
		out.put("dataset", dset);
		out.put("lists", lists);
		final Map<String, Object> sum = new LinkedHashMap<String, Object>();
		sum.put("lists", Integer.valueOf(lists.size()));
		sum.put("concepts", Integer.valueOf(totals[5]));
		sum.put("conceptsCreated", Integer.valueOf(totals[0]));
		sum.put("conceptsChanged", Integer.valueOf(totals[1]));
		sum.put("conceptsMarkedRemoved", Integer.valueOf(totals[2]));
		sum.put("labelsAdded", Integer.valueOf(totals[3]));
		sum.put("labelsRemoved", Integer.valueOf(totals[4]));
		out.put("totals", sum);
		return out;
	}

	// ---------------------------------------------------------------- plan

	/** What the ontology should hold for one list. */
	static final class Plan
	{
		String domain;
		String scheme;
		final Map<Path, Object> schemeFields = new LinkedHashMap<Path, Object>();
		final Map<String, Map<Path, Object>> concepts = new LinkedHashMap<String, Map<Path, Object>>();
		final Map<String, Set<String>> labels = new HashMap<String, Set<String>>(); // concept -> "locale|type|text"
		int notationTooLong;
	}

	@SuppressWarnings("unchecked")
	static Plan plan(final Adaptation pDomain, final Map<String, Object> pValues)
	{
		final Plan p = new Plan();
		p.domain = pDomain.getString(XwPaths.ID);
		p.scheme = TaxonomySync.schemeId(p.domain);
		final String label = pDomain.getString(XwPaths.LABEL) == null ? p.domain : pDomain.getString(XwPaths.LABEL);
		p.schemeFields.put(TaxonomySync.TITLE, TaxonomySync.cut(label, 200));
		p.schemeFields.put(TaxonomySync.NS, TaxonomySync.NAMESPACE + p.domain + "#");
		p.schemeFields.put(TaxonomySync.DESCRIPTION, "The reference list " + p.domain + " of the Reference Data Hub, published as a taxonomy"
			+ (pDomain.getString(XwPaths.STANDARD) == null ? "" : " (" + pDomain.getString(XwPaths.STANDARD) + ")") + ". Codes are kept in the hub.");
		p.schemeFields.put(TaxonomySync.SOURCE_FIELD, TaxonomySync.SOURCE);
		final String top = TaxonomySync.topId(p.domain);
		final Map<Path, Object> root = TaxonomySync.concept(p.scheme, null, TaxonomySync.cut(p.domain, 40), TaxonomySync.cut(label, 200), null,
			pDomain.getString(XwPaths.PUBLISHER) == null ? null : "Published by " + pDomain.getString(XwPaths.PUBLISHER), TaxonomySync.SOURCE + " · " + p.domain);
		p.concepts.put(top, root);
		final List<Map<String, Object>> values = (List<Map<String, Object>>) pValues.get("values");
		final Set<String> codes = new LinkedHashSet<String>();
		for (final Map<String, Object> v : values)
		{
			codes.add(String.valueOf(v.get("code")));
		}
		for (final Map<String, Object> v : values)
		{
			final String code = String.valueOf(v.get("code"));
			final Map<String, String> labels = v.get("labels") instanceof Map ? (Map<String, String>) v.get("labels") : new HashMap<String, String>();
			final String en = labels.get("en") != null ? labels.get("en") : (String) v.get("label");
			final String parent = (String) v.get("parent");
			final String broader = parent != null && codes.contains(parent) && !parent.equals(code) ? TaxonomySync.conceptId(p.domain, parent) : top;
			if (code.length() > 40)
			{
				p.notationTooLong++;
			}
			final boolean retired = Boolean.TRUE.equals(v.get("retired"));
			final String id = TaxonomySync.conceptId(p.domain, code);
			p.concepts.put(id, TaxonomySync.concept(p.scheme, broader, code.length() > 40 ? null : code, TaxonomySync.cut(en, 200),
				TaxonomySync.cut(labels.get("fr"), 200), retired ? "Retired code of " + p.domain + ": kept for history, not for new use." : null,
				TaxonomySync.SOURCE + " · " + p.domain + (retired ? " · retired" : "")));
			final Set<String> alt = new LinkedHashSet<String>();
			for (final Map.Entry<String, String> l : labels.entrySet())
			{
				if (!"en".equals(l.getKey()) && !"fr".equals(l.getKey()) && l.getValue() != null && !l.getValue().trim().isEmpty())
				{
					alt.add(TaxonomySync.cut(l.getKey(), 10) + "|altLabel|" + TaxonomySync.cut(l.getValue().trim(), 250));
				}
			}
			final Object synonyms = v.get("synonyms");
			if (synonyms != null)
			{
				for (final String s : String.valueOf(synonyms).split("[|;]"))
				{
					if (!s.trim().isEmpty() && !s.trim().equalsIgnoreCase(en))
					{
						alt.add("en|altLabel|" + TaxonomySync.cut(s.trim(), 250));
					}
				}
			}
			p.labels.put(id, alt);
		}
		return p;
	}

	private static Map<Path, Object> concept(final String pScheme, final String pBroader, final String pNotation, final String pEn, final String pFr,
		final String pDefinition, final String pSource)
	{
		final Map<Path, Object> m = new LinkedHashMap<Path, Object>();
		m.put(TaxonomySync.SCHEME, pScheme);
		m.put(TaxonomySync.KIND, "class");
		m.put(TaxonomySync.BROADER, pBroader);
		m.put(TaxonomySync.NOTATION, pNotation);
		m.put(TaxonomySync.PREF_EN, pEn);
		m.put(TaxonomySync.PREF_FR, pFr);
		m.put(TaxonomySync.DEFINITION, pDefinition);
		m.put(TaxonomySync.SOURCE_FIELD, TaxonomySync.cut(pSource, 200));
		return m;
	}

	// ---------------------------------------------------------------- write

	static Map<String, Object> apply(final Adaptation pOnto, final Session pSession, final Plan pPlan, final boolean pDryRun)
	{
		final AdaptationTable schemes = pOnto.getTable(Path.parse("/root/ConceptScheme"));
		final AdaptationTable concepts = pOnto.getTable(Path.parse("/root/Concept"));
		final AdaptationTable labels = pOnto.getTable(Path.parse("/root/Label"));
		final Map<String, Adaptation> have = new HashMap<String, Adaptation>();
		TaxonomySync.each(concepts, "./scheme=" + Checks.literal(pPlan.scheme), pSession, c -> have.put(c.getString(TaxonomySync.ID), c));
		final Map<String, List<Adaptation>> haveLabels = new HashMap<String, List<Adaptation>>();
		TaxonomySync.each(labels, "starts-with(./concept," + Checks.literal(TaxonomySync.PREFIX + pPlan.domain + ".") + ")", pSession, l -> haveLabels
			.computeIfAbsent(l.getString(TaxonomySync.CONCEPT), k -> new ArrayList<Adaptation>()).add(l));
		final List<String> create = new ArrayList<String>(), change = new ArrayList<String>(), removed = new ArrayList<String>();
		for (final Map.Entry<String, Map<Path, Object>> e : pPlan.concepts.entrySet())
		{
			final Adaptation c = have.get(e.getKey());
			if (c == null)
			{
				create.add(e.getKey());
			}
			else if (!TaxonomySync.same(c, e.getValue()))
			{
				change.add(e.getKey());
			}
		}
		for (final Map.Entry<String, Adaptation> e : have.entrySet())
		{
			final String source = e.getValue().getString(TaxonomySync.SOURCE_FIELD);
			if (!pPlan.concepts.containsKey(e.getKey()) && e.getKey().startsWith(TaxonomySync.PREFIX) && (source == null || !source.endsWith("removed from the hub")))
			{
				removed.add(e.getKey());
			}
		}
		final List<String[]> addLabels = new ArrayList<String[]>();
		final List<Adaptation> dropLabels = new ArrayList<Adaptation>();
		for (final Map.Entry<String, Set<String>> e : pPlan.labels.entrySet())
		{
			final Set<String> wanted = new LinkedHashSet<String>(e.getValue());
			for (final Adaptation l : haveLabels.getOrDefault(e.getKey(), new ArrayList<Adaptation>()))
			{
				final String key = l.getString(TaxonomySync.LOCALE) + "|" + l.getString(TaxonomySync.LABEL_TYPE) + "|" + l.getString(TaxonomySync.TEXT);
				if (!wanted.remove(key))
				{
					dropLabels.add(l);
				}
			}
			for (final String w : wanted)
			{
				final String[] parts = w.split("\\|", 3);
				addLabels.add(new String[] { e.getKey(), parts[0], parts[1], parts[2] });
			}
		}
		final Adaptation scheme = schemes.lookupAdaptationByPrimaryKey(schemes.computePrimaryKey(new Object[] { pPlan.scheme }));
		final boolean schemeChange = scheme == null || !TaxonomySync.same(scheme, pPlan.schemeFields);
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("domain", pPlan.domain);
		out.put("scheme", pPlan.scheme);
		out.put("schemeCreated", Boolean.valueOf(scheme == null));
		out.put("concepts", Integer.valueOf(pPlan.concepts.size()));
		out.put("conceptsCreated", Integer.valueOf(create.size()));
		out.put("conceptsChanged", Integer.valueOf(change.size()));
		out.put("conceptsMarkedRemoved", Integer.valueOf(removed.size()));
		out.put("labelsAdded", Integer.valueOf(addLabels.size()));
		out.put("labelsRemoved", Integer.valueOf(dropLabels.size()));
		if (pPlan.notationTooLong > 0)
		{
			out.put("notationsLeftOut", Integer.valueOf(pPlan.notationTooLong) + " code(s) longer than 40 characters: no notation, the id still carries the code");
		}
		if (pDryRun || (!schemeChange && create.isEmpty() && change.isEmpty() && removed.isEmpty() && addLabels.isEmpty() && dropLabels.isEmpty()))
		{
			return out;
		}
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, pOnto.getHome()).execute(pContext -> {
			if (schemeChange)
			{
				final ValueContextForUpdate v = scheme == null ? pContext.getContextForNewOccurrence(schemes) : pContext.getContext(scheme.getAdaptationName());
				v.setValue(pPlan.scheme, TaxonomySync.ID);
				TaxonomySync.copy(v, pPlan.schemeFields);
				v.setValue(new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date()), TaxonomySync.VERSION);
				TaxonomySync.write(pContext, schemes, scheme, v);
			}
			// parents first, so a broader concept exists when its narrower ones are written
			for (final String id : TaxonomySync.parentsFirst(create, pPlan))
			{
				final ValueContextForUpdate v = pContext.getContextForNewOccurrence(concepts);
				v.setValue(id, TaxonomySync.ID);
				TaxonomySync.copy(v, pPlan.concepts.get(id));
				pContext.doCreateOccurrence(v, concepts);
			}
			for (final String id : change)
			{
				final Adaptation c = have.get(id);
				final ValueContextForUpdate v = pContext.getContext(c.getAdaptationName());
				TaxonomySync.copy(v, pPlan.concepts.get(id));
				pContext.doModifyContent(c, v);
			}
			for (final String id : removed)
			{
				final Adaptation c = have.get(id);
				final ValueContextForUpdate v = pContext.getContext(c.getAdaptationName());
				final String source = c.getString(TaxonomySync.SOURCE_FIELD);
				v.setValue(TaxonomySync.cut((source == null ? TaxonomySync.SOURCE : source) + " · removed from the hub", 200), TaxonomySync.SOURCE_FIELD);
				pContext.doModifyContent(c, v);
			}
			for (final Adaptation l : dropLabels)
			{
				pContext.doDelete(l.getAdaptationName(), false);
			}
			for (final String[] l : addLabels)
			{
				final ValueContextForUpdate v = pContext.getContextForNewOccurrence(labels);
				v.setValue(l[0], TaxonomySync.CONCEPT);
				v.setValue(l[1], TaxonomySync.LOCALE);
				v.setValue(l[2], TaxonomySync.LABEL_TYPE);
				v.setValue(l[3], TaxonomySync.TEXT);
				pContext.doCreateOccurrence(v, labels);
			}
		});
		if (result.hasFailed())
		{
			throw new HubData.Refused(409, "Taxonomy " + pPlan.scheme + " not written: " + result.getExceptionFullMessage(Locale.ENGLISH));
		}
		return out;
	}

	private static void write(final ProcedureContext pContext, final AdaptationTable pTable, final Adaptation pExisting, final ValueContextForUpdate pValues)
		throws com.orchestranetworks.service.OperationException
	{
		if (pExisting == null)
		{
			pContext.doCreateOccurrence(pValues, pTable);
		}
		else
		{
			pContext.doModifyContent(pExisting, pValues);
		}
	}

	/** Concepts to create, a parent before its children (the top concept first). */
	static List<String> parentsFirst(final List<String> pIds, final Plan pPlan)
	{
		final Set<String> todo = new LinkedHashSet<String>(pIds), done = new LinkedHashSet<String>();
		while (!todo.isEmpty())
		{
			boolean progressed = false;
			for (final String id : new ArrayList<String>(todo))
			{
				final Object broader = pPlan.concepts.get(id).get(TaxonomySync.BROADER);
				if (broader == null || !todo.contains(broader) || done.contains(broader))
				{
					done.add(id);
					todo.remove(id);
					progressed = true;
				}
			}
			if (!progressed)
			{
				done.addAll(todo); // a cycle in the hub's parents: written as is, the ontology's NoCycle check reports it
				break;
			}
		}
		return new ArrayList<String>(done);
	}

	/** Sets each field, converting text through the field's own type (a namespace is an anyURI, not a String). */
	private static void copy(final ValueContextForUpdate pValues, final Map<Path, Object> pFields)
	{
		for (final Map.Entry<Path, Object> f : pFields.entrySet())
		{
			Object value = f.getValue();
			final com.orchestranetworks.schema.SchemaNode node = pValues.getNode(f.getKey());
			if (value instanceof String && node != null && node.getFacetOnTableReference() == null)
			{
				value = node.parseXsString((String) value);
			}
			pValues.setValue(value, f.getKey());
		}
	}

	private static boolean same(final Adaptation pRecord, final Map<Path, Object> pFields)
	{
		for (final Map.Entry<Path, Object> f : pFields.entrySet())
		{
			final Object have = pRecord.get(f.getKey());
			if (!Objects.equals(have == null ? null : String.valueOf(have), f.getValue() == null ? null : String.valueOf(f.getValue())))
			{
				return false;
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- helpers

	static Adaptation ontology(final Repository pRepository, final Session pSession, final String pDataspace, final String pDataset)
	{
		if (!pDataspace.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}") || !pDataset.matches("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}"))
		{
			throw new HubData.Refused(400, "Invalid ontology dataspace or dataset name");
		}
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(pDataspace));
		final Adaptation onto = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(pDataset));
		if (onto == null)
		{
			throw new HubData.Refused(404, "No ontology dataset " + pDataspace + "/" + pDataset + " (is the Ontology module installed? set ebx.refdata.taxonomy.dataspace)");
		}
		if (pSession.getPermissions().getHomeAccessPermission(home).isHidden() || pSession.getPermissions().getAdaptationAccessPermission(onto).isHidden())
		{
			throw new HubData.Refused(403, "You may not read the ontology dataset " + pDataspace + "/" + pDataset);
		}
		for (final String t : new String[] { "/root/ConceptScheme", "/root/Concept", "/root/Label" })
		{
			if (onto.getSchemaNode().getNode(Path.parse(t)) == null)
			{
				throw new HubData.Refused(409, pDataspace + "/" + pDataset + " is not an Ontology module dataset (no " + t + ")");
			}
		}
		return onto;
	}

	private static void each(final AdaptationTable pTable, final String pXPath, final Session pSession, final java.util.function.Consumer<Adaptation> pDo)
	{
		final Request request = pTable.createRequest();
		request.setSession(pSession);
		request.setXPathFilter(pXPath);
		final RequestResult rows = request.execute();
		try
		{
			for (Adaptation r; (r = rows.nextAdaptation()) != null;)
			{
				pDo.accept(r);
			}
		}
		finally
		{
			rows.close();
		}
	}

	static String schemeId(final String pDomain)
	{
		return TaxonomySync.cut(TaxonomySync.SCHEME_PREFIX + pDomain, 60);
	}

	static String topId(final String pDomain)
	{
		return TaxonomySync.PREFIX + pDomain;
	}

	/** {@code rh.<domain>.<code>}; a code with other characters than letters, digits, - _ . (or too long) gets a hash suffix. */
	static String conceptId(final String pDomain, final String pCode)
	{
		final String safe = pCode.replaceAll("[^A-Za-z0-9_.\\-]", "_");
		final String id = TaxonomySync.PREFIX + pDomain + "." + safe;
		if (safe.equals(pCode) && id.length() <= 120)
		{
			return id;
		}
		final String hash = TaxonomySync.sha1(pCode).substring(0, 8);
		return TaxonomySync.cut(id, 111) + "~" + hash;
	}

	static String sha1(final String pText)
	{
		try
		{
			final byte[] d = MessageDigest.getInstance("SHA-1").digest(pText.getBytes(StandardCharsets.UTF_8));
			final StringBuilder s = new StringBuilder();
			for (final byte b : d)
			{
				s.append(String.format("%02x", Integer.valueOf(b & 0xff)));
			}
			return s.toString();
		}
		catch (final java.security.NoSuchAlgorithmException ex)
		{
			throw new IllegalStateException(ex);
		}
	}

	static String cut(final String pText, final int pMax)
	{
		return pText == null ? null : pText.length() <= pMax ? pText : pText.substring(0, pMax);
	}
}
