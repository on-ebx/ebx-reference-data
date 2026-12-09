package com.on.ebx.refdata.core;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.on.ebx.refdata.RefDataPaths;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.PrimaryKey;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestPagination;
import com.onwbp.adaptation.RequestResult;
import com.onwbp.adaptation.RequestSortCriteria;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.schema.SchemaTypeName;
import com.orchestranetworks.service.AccessPermission;
import com.orchestranetworks.service.Session;

/**
 * Read access to a Reference Data Hub dataset on behalf of a user. Every read goes through the caller's session:
 * the dataspace, dataset, table and field permissions of EBX apply (hidden fields are left out, a hidden table is
 * refused), and record-level access rules apply to the requests ({@link Request#setSession}).
 */
public final class HubData
{
	/** A refusal with its HTTP status and a message safe to show. */
	public static final class Refused extends RuntimeException
	{
		private static final long serialVersionUID = 1L;
		public final int status;

		public Refused(final int pStatus, final String pMessage)
		{
			super(pMessage);
			this.status = pStatus;
		}
	}

	/** One lookup route: a type of code, its table and the fields a code may match, in order. */
	static final Map<String, String[]> LOOKUPS = new LinkedHashMap<String, String[]>();

	static
	{
		HubData.LOOKUPS.put("country", new String[] { "Country", "alpha2", "alpha3", "numericCode" });
		HubData.LOOKUPS.put("subdivision", new String[] { "Subdivision", "code" });
		HubData.LOOKUPS.put("continent", new String[] { "Continent", "code" });
		HubData.LOOKUPS.put("currency", new String[] { "Currency", "code", "numericCode" });
		HubData.LOOKUPS.put("language", new String[] { "Language", "code" });
		HubData.LOOKUPS.put("legalform", new String[] { "LegalForm", "code" });
		HubData.LOOKUPS.put("registrationauthority", new String[] { "RegistrationAuthority", "code" });
		HubData.LOOKUPS.put("icd10", new String[] { "Icd10Cm", "code" });
		HubData.LOOKUPS.put("ucum", new String[] { "UcumUnit", "code" });
		HubData.LOOKUPS.put("dosageform", new String[] { "DosageForm", "name" });
		HubData.LOOKUPS.put("route", new String[] { "AdministrationRoute", "name" });
		HubData.LOOKUPS.put("substance", new String[] { "Substance", "name", "pubchemCid", "inchiKey" });
		HubData.LOOKUPS.put("product", new String[] { "Product", "productNdc" });
		HubData.LOOKUPS.put("package", new String[] { "ProductPackage", "packageNdc", "gtin14", "upcA" });
		HubData.LOOKUPS.put("gtin", new String[] { "ProductPackage", "gtin14" });
		HubData.LOOKUPS.put("gs1ai", new String[] { "Gs1ApplicationIdentifier", "ai" });
	}

	/** Fields searched by text, when the table has them (besides its primary key). */
	private static final String[] SEARCH_FIELDS = { "name", "title", "label", "brandName", "genericName", "localName", "nativeName", "code" };

	private final Session session;
	private final Adaptation dataset;
	private final Locale locale;

	private HubData(final Session pSession, final Adaptation pDataset, final Locale pLocale)
	{
		this.session = pSession;
		this.dataset = pDataset;
		this.locale = pLocale == null ? Locale.ENGLISH : pLocale;
	}

	/** Opens the hub dataset for the session; 404 when absent, 403 when the user may not see it. */
	public static HubData open(final Repository pRepository, final Session pSession, final String pDataspace, final String pDataset,
		final Locale pLocale)
	{
		if (!Checks.matches(Checks.DATASPACE, pDataspace) || !Checks.matches(Checks.TABLE, pDataset))
		{
			throw new Refused(400, "Invalid dataspace or dataset name");
		}
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(pDataspace));
		final Adaptation dataset = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(pDataset));
		if (dataset == null || dataset.getSchemaNode().getNode(Path.parse("/root/ReferenceSource")) == null)
		{
			throw new Refused(404, "No Reference Data Hub dataset " + pDataspace + "/" + pDataset);
		}
		if (pSession.getPermissions().getHomeAccessPermission(home).isHidden()
			|| pSession.getPermissions().getAdaptationAccessPermission(dataset).isHidden())
		{
			throw new Refused(403, "You may not read this dataset");
		}
		return new HubData(pSession, dataset, pLocale);
	}

	public Adaptation dataset()
	{
		return this.dataset;
	}

	public Session session()
	{
		return this.session;
	}

	// ---------------------------------------------------------------- tables

	/** The hub's reference tables the user may see, with their key fields and labels (configuration tables left out). */
	public List<Map<String, Object>> tables()
	{
		final List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
		for (final SchemaNode node : this.dataset.getSchemaNode().getNode(Path.parse("/root")).getNodeChildren())
		{
			if (!node.isTableNode() || RefDataPaths.CONFIG_TABLES.contains(node.getPathInSchema().getLastStep().format())
				|| this.session.getPermissions().getNodeAccessPermission(node, this.dataset).isHidden())
			{
				continue;
			}
			final Map<String, Object> table = new LinkedHashMap<String, Object>();
			table.put("name", node.getPathInSchema().getLastStep().format());
			table.put("label", node.getLabel(this.locale));
			final List<String> keys = new ArrayList<String>();
			for (final SchemaNode key : node.getTablePrimaryKeyNodes())
			{
				keys.add(key.getPathInSchema().getLastStep().format());
			}
			table.put("primaryKey", keys);
			out.add(table);
		}
		return out;
	}

	/** A table of the hub the user may read; 404 for an unknown name, 403 for a hidden one. */
	public AdaptationTable table(final String pName)
	{
		if (!Checks.matches(Checks.TABLE, pName))
		{
			throw new Refused(400, "Invalid table name");
		}
		final SchemaNode node = this.dataset.getSchemaNode().getNode(Path.parse("/root/" + pName));
		if (node == null || !node.isTableNode())
		{
			throw new Refused(404, "No table " + pName);
		}
		if (this.session.getPermissions().getNodeAccessPermission(node, this.dataset).isHidden())
		{
			throw new Refused(403, "You may not read table " + pName);
		}
		return this.dataset.getTable(node.getPathInSchema());
	}

	public int count(final AdaptationTable pTable, final String pXPath)
	{
		final Request request = pTable.createRequest();
		request.setSession(this.session);
		if (pXPath != null)
		{
			request.setXPathFilter(pXPath);
		}
		final RequestResult result = request.execute();
		try
		{
			return result.getSize();
		}
		finally
		{
			result.close();
		}
	}

	/**
	 * One page of records, keyset-paginated: {@code pAfter} is the primary key (as returned in {@code next}) of the
	 * last record of the previous page, so a page costs the same at the end of a large table as at its start.
	 */
	public Map<String, Object> page(final AdaptationTable pTable, final String pText, final String pAfter, final int pLimit)
	{
		final Request request = pTable.createRequest();
		request.setSession(this.session);
		final String filter = this.searchFilter(pTable, pText);
		if (filter != null)
		{
			request.setXPathFilter(filter);
		}
		request.setOrderByPrimaryKey();
		final RequestPagination pagination = request.paginate();
		// EBX refuses pages under 3 records: ask for at least 3 and return pLimit of them
		pagination.setPageSize(Math.max(3, pLimit));
		final RequestPagination.Page page;
		if (pAfter == null || pAfter.isEmpty())
		{
			page = pagination.getFirstPage();
		}
		else
		{
			final PrimaryKey after;
			try
			{
				after = PrimaryKey.parseString(pAfter);
			}
			catch (final RuntimeException ex)
			{
				throw new Refused(400, "Invalid cursor");
			}
			page = pagination.getNextPage(after);
			if (page == null)
			{
				throw new Refused(400, "Cursor no longer valid (its record is gone): start again from the first page");
			}
		}
		final List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
		Adaptation last = null;
		boolean more = page.hasNextPage();
		for (final Adaptation record : page.getRows())
		{
			if (rows.size() == pLimit)
			{
				more = true;
				break;
			}
			rows.add(this.record(record, false));
			last = record;
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("table", pTable.getTablePath().getLastStep().format());
		out.put("records", rows);
		out.put("next", more && last != null ? last.getOccurrencePrimaryKey().format() : null);
		return out;
	}

	/** The XPath of a text search over the key and name-like fields, or null for no text. */
	String searchFilter(final AdaptationTable pTable, final String pText)
	{
		if (pText == null || pText.trim().isEmpty())
		{
			return null;
		}
		final String text = pText.trim();
		if (!Checks.matches(Checks.SEARCH, text))
		{
			throw new Refused(400, "Search text: 1 to 100 letters, digits or common punctuation");
		}
		final String literal = Checks.literal(text);
		if (literal == null)
		{
			throw new Refused(400, "Search text cannot contain both kinds of quote");
		}
		final List<String> fields = new ArrayList<String>();
		for (final SchemaNode key : pTable.getTableNode().getTablePrimaryKeyNodes())
		{
			fields.add(key.getPathInSchema().getLastStep().format());
		}
		final SchemaNode root = pTable.getTableOccurrenceRootNode();
		for (final String name : HubData.SEARCH_FIELDS)
		{
			final SchemaNode node = root.getNode(Path.parse("./" + name));
			if (node != null && node.isTerminalValue() && !fields.contains(name) && HubData.isText(node))
			{
				fields.add(name);
			}
		}
		final StringBuilder xpath = new StringBuilder();
		for (final String field : fields)
		{
			xpath.append(xpath.length() == 0 ? "" : " or ").append("osd:contains-case-insensitive(./").append(field).append(',').append(literal).append(')');
		}
		return xpath.toString();
	}

	private static boolean isText(final SchemaNode pNode)
	{
		final SchemaTypeName type = pNode.getXsTypeName();
		return SchemaTypeName.XS_STRING.equals(type) || SchemaTypeName.OSD_TEXT.equals(type);
	}

	/** A record by its primary key (its string form: the value itself for a one-field key). */
	public Adaptation record(final AdaptationTable pTable, final String pKey)
	{
		if (!Checks.matches(Checks.CODE, pKey))
		{
			throw new Refused(400, "Invalid key");
		}
		final SchemaNode[] keys = pTable.getTableNode().getTablePrimaryKeyNodes();
		final PrimaryKey key;
		try
		{
			if (keys.length == 1)
			{
				key = pTable.computePrimaryKey(new Object[] { keys[0].parseXsString(pKey) });
			}
			else
			{
				key = PrimaryKey.parseString(pKey);
			}
		}
		catch (final Exception ex)
		{
			throw new Refused(400, "Invalid key for table " + pTable.getTablePath().getLastStep().format());
		}
		final Adaptation record = pTable.lookupAdaptationByPrimaryKey(key);
		if (record == null || !this.visible(pTable, record))
		{
			throw new Refused(404, "No record " + pKey);
		}
		return record;
	}

	/** True when record-level permissions let the session see the record. */
	private boolean visible(final AdaptationTable pTable, final Adaptation pRecord)
	{
		return !this.session.getPermissions().getAdaptationAccessPermission(pRecord).isHidden();
	}

	/** Field plan per table node: the nodes to serialize, computed once (weak keys, so a republished model drops it). */
	private static final Map<SchemaNode, List<SchemaNode>> PLANS = java.util.Collections
		.synchronizedMap(new java.util.WeakHashMap<SchemaNode, List<SchemaNode>>());

	static List<SchemaNode> plan(final SchemaNode pParent)
	{
		List<SchemaNode> plan = HubData.PLANS.get(pParent);
		if (plan == null)
		{
			plan = new ArrayList<SchemaNode>();
			for (final SchemaNode node : pParent.getNodeChildren())
			{
				if (!node.isAssociationNode() && !SchemaTypeName.OSD_MEDIA.equals(node.getXsTypeName()))
				{
					plan.add(node);
				}
			}
			plan = java.util.Collections.unmodifiableList(plan);
			HubData.PLANS.put(pParent, plan);
		}
		return plan;
	}

	/** A record as JSON values: every field the user may see, except associations and digital assets. */
	public Map<String, Object> record(final Adaptation pRecord, final boolean pWithLabels)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("_key", pRecord.getOccurrencePrimaryKey().format());
		out.put("_label", pRecord.getLabelOrName(this.locale));
		SchemaNode root = pRecord.getSchemaNode();
		if (root.isTableNode())
		{
			root = root.getTableOccurrenceRootNode();
		}
		this.fields(pRecord, root, out, pWithLabels);
		return out;
	}

	private void fields(final Adaptation pRecord, final SchemaNode pParent, final Map<String, Object> pOut, final boolean pWithLabels)
	{
		for (final SchemaNode node : HubData.plan(pParent))
		{
			final AccessPermission permission = this.session.getPermissions().getNodeAccessPermission(node, pRecord);
			if (permission.isHidden())
			{
				continue;
			}
			final String name = node.getPathInSchema().getLastStep().format();
			if (node.isComplex() && !node.isTerminalValue())
			{
				final Map<String, Object> group = new LinkedHashMap<String, Object>();
				this.fields(pRecord, node, group, pWithLabels);
				pOut.put(name, group);
				continue;
			}
			final Object value = pRecord.get(node);
			pOut.put(name, HubData.plain(value));
			if (pWithLabels && value != null && node.getFacetOnTableReference() != null)
			{
				final Adaptation target = node.getFacetOnTableReference().getLinkedRecord(pRecord);
				if (target != null && !this.session.getPermissions().getAdaptationAccessPermission(target).isHidden())
				{
					pOut.put(name + "_label", target.getLabelOrName(this.locale));
				}
			}
		}
	}

	static Object plain(final Object pValue)
	{
		if (pValue == null || pValue instanceof String || pValue instanceof Number || pValue instanceof Boolean || pValue instanceof Date)
		{
			return pValue;
		}
		if (pValue instanceof List)
		{
			final List<Object> out = new ArrayList<Object>();
			for (final Object item : (List<?>) pValue)
			{
				out.add(HubData.plain(item));
			}
			return out;
		}
		return String.valueOf(pValue);
	}

	// ---------------------------------------------------------------- lookups

	public static List<String> lookupTypes()
	{
		return new ArrayList<String>(HubData.LOOKUPS.keySet());
	}

	/** Resolves a code of a type (a country by alpha-2, alpha-3 or numeric code, a package by NDC, GTIN or UPC…). */
	public Map<String, Object> lookup(final String pType, final String pCode)
	{
		final String type = pType == null ? "" : pType.toLowerCase(Locale.ROOT);
		final String[] route = HubData.LOOKUPS.get(type);
		if (route == null)
		{
			throw new Refused(400, "Unknown type; one of " + HubData.LOOKUPS.keySet());
		}
		if (!Checks.matches(Checks.CODE, pCode))
		{
			throw new Refused(400, "Invalid code");
		}
		String code = pCode.trim();
		if ("gtin".equals(type))
		{
			code = Checks.gtin14(code);
			if (code == null)
			{
				final Map<String, Object> out = new LinkedHashMap<String, Object>();
				out.put("found", Boolean.FALSE);
				out.put("reason", "not a valid GTIN (length or check digit)");
				return out;
			}
		}
		final AdaptationTable table = this.table(route[0]);
		final List<String> variants = new ArrayList<String>();
		variants.add(code);
		if (!code.toUpperCase(Locale.ROOT).equals(code))
		{
			variants.add(code.toUpperCase(Locale.ROOT));
		}
		if (!code.toLowerCase(Locale.ROOT).equals(code))
		{
			variants.add(code.toLowerCase(Locale.ROOT));
		}
		for (int i = 1; i < route.length; i++)
		{
			final SchemaNode node = table.getTableOccurrenceRootNode().getNode(Path.parse("./" + route[i]));
			if (node == null)
			{
				continue;
			}
			for (final String variant : variants)
			{
				final String literal = Checks.literal(variant);
				if (literal == null)
				{
					continue;
				}
				final Adaptation found = HubData.isSoleKey(table, route[i]) ? this.byKey(table, variant)
					: this.first(table, "./" + route[i] + "=" + literal, null);
				if (found != null)
				{
					final Map<String, Object> out = new LinkedHashMap<String, Object>();
					out.put("found", Boolean.TRUE);
					out.put("type", type);
					out.put("table", route[0]);
					out.put("matchedField", route[i]);
					HubData.lifecycle(found, out);
					out.put("record", this.record(found, true));
					return out;
				}
			}
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("found", Boolean.FALSE);
		out.put("type", type);
		out.put("table", route[0]);
		return out;
	}

	/** True when the field is the whole primary key of the table (a direct key lookup then replaces a filtered scan). */
	static boolean isSoleKey(final AdaptationTable pTable, final String pField)
	{
		final Path[] key = pTable.getPrimaryKeySpec();
		return key.length == 1 && key[0].equals(Path.parse("./" + pField));
	}

	/** A record by primary key in constant time, or null when absent or hidden from the session. */
	Adaptation byKey(final AdaptationTable pTable, final String pKey)
	{
		final Adaptation found;
		try
		{
			found = pTable.lookupAdaptationByPrimaryKey(PrimaryKey.parseString(pKey));
		}
		catch (final RuntimeException ex)
		{
			return null;
		}
		return found == null || this.session.getPermissions().getAdaptationAccessPermission(found).isHidden() ? null : found;
	}

	Adaptation first(final AdaptationTable pTable, final String pXPath, final RequestSortCriteria pSort)
	{
		final Request request = pTable.createRequest();
		request.setSession(this.session);
		request.setXPathFilter(pXPath);
		if (pSort != null)
		{
			request.setSortCriteria(pSort);
		}
		request.setFetchSize(1);
		final RequestResult result = request.execute();
		try
		{
			return result.nextAdaptation();
		}
		finally
		{
			result.close();
		}
	}

	List<Adaptation> all(final AdaptationTable pTable, final String pXPath, final int pMax)
	{
		final Request request = pTable.createRequest();
		request.setSession(this.session);
		if (pXPath != null)
		{
			request.setXPathFilter(pXPath);
		}
		request.setOrderByPrimaryKey();
		final List<Adaptation> out = new ArrayList<Adaptation>();
		final RequestResult result = request.execute();
		try
		{
			for (Adaptation row = result.nextAdaptation(); row != null && out.size() < pMax; row = result.nextAdaptation())
			{
				out.add(row);
			}
		}
		finally
		{
			result.close();
		}
		return out;
	}

	// ---------------------------------------------------------------- validation

	/** Format check, then existence in the hub when the type has a table. */
	static final Path LIFECYCLE_STATUS = Path.parse("./lifecycle/status");
	static final Path LIFECYCLE_REPLACED_BY = Path.parse("./lifecycle/replacedBy");
	static final Path LIFECYCLE_VALID_TO = Path.parse("./lifecycle/validTo");

	/** status (Active unless the record says Retired), active, and for a retired code its successor and end date. */
	static void lifecycle(final Adaptation pRecord, final Map<String, Object> pOut)
	{
		final SchemaNode root = pRecord.getContainerTable().getTableOccurrenceRootNode();
		if (root.getNode(HubData.LIFECYCLE_STATUS) == null)
		{
			return;
		}
		final Object status = pRecord.get(HubData.LIFECYCLE_STATUS);
		final boolean retired = "Retired".equals(status);
		pOut.put("status", retired ? "Retired" : "Active");
		pOut.put("active", Boolean.valueOf(!retired));
		if (retired)
		{
			pOut.put("replacedBy", pRecord.get(HubData.LIFECYCLE_REPLACED_BY));
			pOut.put("validTo", HubData.plain(pRecord.get(HubData.LIFECYCLE_VALID_TO)));
		}
	}

	public Map<String, Object> validate(final String pType, final String pValue)
	{
		if (!Checks.matches(Checks.CODE, pValue))
		{
			throw new Refused(400, "Invalid value");
		}
		final Map<String, Object> shape = Checks.shape(pType == null ? "" : pType, pValue);
		if (shape == null)
		{
			throw new Refused(400, "Unknown type; one of country, subdivision, currency, language, icd10, ucum, gtin, lei, ndc, legalform");
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>(shape);
		out.put("type", pType.toLowerCase(Locale.ROOT));
		out.put("value", pValue);
		final boolean wellFormed = Boolean.TRUE.equals(shape.get("wellFormed"));
		final String lookupType = "ndc".equalsIgnoreCase(pType) ? (pValue.split("-").length == 3 ? "package" : "product") : pType.toLowerCase(Locale.ROOT);
		if (wellFormed && HubData.LOOKUPS.containsKey(lookupType))
		{
			final Map<String, Object> found = this.lookup(lookupType, String.valueOf(shape.get("normalized")));
			out.put("known", found.get("found"));
			if (Boolean.TRUE.equals(found.get("found")))
			{
				for (final String k : new String[] { "status", "active", "replacedBy", "validTo" })
				{
					if (found.containsKey(k))
					{
						out.put(k, found.get(k));
					}
				}
				out.put("record", found.get("record"));
			}
			// a retired code is known but no longer valid for new data: the answer says what replaces it
			out.put("valid", Boolean.valueOf(Boolean.TRUE.equals(found.get("found")) && !Boolean.FALSE.equals(found.get("active"))));
		}
		else
		{
			out.put("known", null);
			out.put("valid", Boolean.valueOf(wellFormed));
		}
		return out;
	}

	// ---------------------------------------------------------------- hierarchy

	/** Ancestors and children of a record of a table that has a {@code parent} reference to itself (ICD-10-CM). */
	public Map<String, Object> hierarchy(final String pTable, final String pKey, final int pChildren)
	{
		final AdaptationTable table = this.table(pTable);
		final SchemaNode parentNode = table.getTableOccurrenceRootNode().getNode(Path.parse("./parent"));
		if (parentNode == null || parentNode.getFacetOnTableReference() == null
			|| !parentNode.getFacetOnTableReference().getTablePath().equals(table.getTablePath()))
		{
			throw new Refused(400, "Table " + pTable + " has no hierarchy (no parent reference to itself)");
		}
		final Adaptation record = this.record(table, pKey);
		final List<Map<String, Object>> ancestors = new ArrayList<Map<String, Object>>();
		Adaptation current = parentNode.getFacetOnTableReference().getLinkedRecord(record);
		for (int guard = 0; current != null && guard < 20; guard++)
		{
			if (!this.visible(table, current))
			{
				break;
			}
			ancestors.add(0, HubData.brief(current, this.locale));
			current = parentNode.getFacetOnTableReference().getLinkedRecord(current);
		}
		final String literal = Checks.literal(record.getOccurrencePrimaryKey().format());
		final List<Map<String, Object>> children = new ArrayList<Map<String, Object>>();
		int childCount = 0;
		if (literal != null)
		{
			childCount = this.count(table, "./parent=" + literal);
			for (final Adaptation child : this.all(table, "./parent=" + literal, pChildren))
			{
				children.add(HubData.brief(child, this.locale));
			}
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("record", this.record(record, true));
		out.put("ancestors", ancestors);
		out.put("children", children);
		out.put("childCount", Integer.valueOf(childCount));
		return out;
	}

	static Map<String, Object> brief(final Adaptation pRecord, final Locale pLocale)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("_key", pRecord.getOccurrencePrimaryKey().format());
		out.put("_label", pRecord.getLabelOrName(pLocale));
		return out;
	}

	// ---------------------------------------------------------------- FX

	/**
	 * Converts an amount with the ECB reference rates of the hub (all quoted against EUR), on the latest rate date on or
	 * before {@code pDate} (today when null).
	 */
	public Map<String, Object> convert(final String pFrom, final String pTo, final BigDecimal pAmount, final String pDate)
	{
		final String from = pFrom == null ? "" : pFrom.trim().toUpperCase(Locale.ROOT);
		final String to = pTo == null ? "" : pTo.trim().toUpperCase(Locale.ROOT);
		if (!from.matches("[A-Z]{3}") || !to.matches("[A-Z]{3}"))
		{
			throw new Refused(400, "from and to are ISO 4217 codes");
		}
		if (pDate != null && !pDate.matches("\\d{4}-\\d{2}-\\d{2}"))
		{
			throw new Refused(400, "date is yyyy-MM-dd");
		}
		final BigDecimal amount = pAmount == null ? BigDecimal.ONE : pAmount;
		if (amount.abs().compareTo(new BigDecimal("1e15")) > 0)
		{
			throw new Refused(400, "amount out of range");
		}
		final AdaptationTable rates = this.table("ExchangeRate");
		final Object[] fromRate = this.rate(rates, from, pDate);
		final Object[] toRate = this.rate(rates, to, pDate);
		if (fromRate == null || toRate == null)
		{
			throw new Refused(404, "No reference rate for " + (fromRate == null ? from : to) + (pDate == null ? "" : " on or before " + pDate));
		}
		final BigDecimal cross = ((BigDecimal) toRate[0]).divide((BigDecimal) fromRate[0], MathContext.DECIMAL64);
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("from", from);
		out.put("to", to);
		out.put("amount", amount);
		out.put("rate", cross.round(new MathContext(10, RoundingMode.HALF_EVEN)));
		out.put("result", amount.multiply(cross).setScale(4, RoundingMode.HALF_EVEN));
		out.put("rateDateFrom", fromRate[1]);
		out.put("rateDateTo", toRate[1]);
		out.put("source", "ECB euro foreign exchange reference rates (via the hub)");
		return out;
	}

	/** {rate vs EUR, date}; EUR itself is 1. */
	private Object[] rate(final AdaptationTable pRates, final String pCurrency, final String pDate)
	{
		if ("EUR".equals(pCurrency))
		{
			return new Object[] { BigDecimal.ONE, pDate };
		}
		final String xpath = "./quote='" + pCurrency + "'" + (pDate == null ? "" : " and not(date-greater-than(./rateDate,'" + pDate + "'))");
		final RequestSortCriteria sort = new RequestSortCriteria().add(Path.parse("./rateDate"), false);
		final Adaptation row = this.first(pRates, xpath, sort);
		if (row == null)
		{
			return null;
		}
		final Object rate = row.get(Path.parse("./rate"));
		final Object date = row.get(Path.parse("./rateDate"));
		return rate instanceof BigDecimal ? new Object[] { rate, date } : null;
	}
}
