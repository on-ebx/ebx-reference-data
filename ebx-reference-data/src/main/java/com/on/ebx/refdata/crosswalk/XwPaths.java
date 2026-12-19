package com.on.ebx.refdata.crosswalk;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.PrimaryKey;
import com.orchestranetworks.schema.Path;

/** Table and field names of the crosswalk tables of the hub's model (tools/crosswalk_xsd.py). */
public final class XwPaths
{
	public static final String CATEGORY = "XwCategory";
	public static final String DOMAIN = "XwDomain";
	public static final String REFERENCE_VALUE = "XwReferenceValue";
	public static final String REGISTRATION = "XwRegistration";
	public static final String VALUE_LABEL = "XwValueLabel";
	public static final String ATTRIBUTE = "XwAttribute";
	public static final String ATTRIBUTE_VALUE = "XwAttributeValue";
	public static final String APPLICATION_VALUE = "XwApplicationValue";
	public static final String HIERARCHY = "XwHierarchy";
	public static final String HIERARCHY_NODE = "XwHierarchyNode";

	static final Path ID = Path.parse("./id");
	static final Path LABEL = Path.parse("./label");
	static final Path KIND = Path.parse("./kind");
	static final Path CATEGORY_FIELD = Path.parse("./category");
	static final Path DESCRIPTION = Path.parse("./description");
	static final Path PARENT_DOMAIN = Path.parse("./parentDomain");
	static final Path APPLICATION = Path.parse("./application");
	static final Path APPLICATION_NAME = Path.parse("./applicationDomainName");
	static final Path INBOUND = Path.parse("./inboundMapping");
	static final Path OUTBOUND = Path.parse("./outboundMapping");
	static final Path HUB_TABLE = Path.parse("./hubTable");
	static final Path HUB_CODE = Path.parse("./hubCodeField");
	static final Path HUB_LABEL = Path.parse("./hubLabelField");
	static final Path HUB_ALT = Path.parse("./hubAltFields");
	static final Path POLICY = Path.parse("./matchPolicy");
	static final Path AUTO_APPROVE = Path.parse("./autoApproveAt");
	static final Path SENSITIVE = Path.parse("./sensitive");
	static final Path STANDARD = Path.parse("./standard");
	static final Path LANGUAGES = Path.parse("./languages");
	static final Path STEWARD_ROLE = Path.parse("./stewardRole");
	static final Path DESCRIPTION_FIELD = Path.parse("./description");
	static final Path ORDER = Path.parse("./order");
	static final Path SCOPE = Path.parse("./scope");
	static final Path PUBLISHER = Path.parse("./publisher");
	static final Path SOURCE_URL = Path.parse("./sourceUrl");
	static final Path OWNER = Path.parse("./owner");
	static final Path GLOSSARY_TERM = Path.parse("./glossaryTerm");
	static final Path REGISTRATION_FIELD = Path.parse("./registration");
	static final Path ORIGIN = Path.parse("./origin");
	// 1.7: where the values come from, subscription licence, generated codes
	static final Path SOURCE = Path.parse("./source");
	static final Path SOURCE_DATASPACE = Path.parse("./sourceDataspace");
	static final Path SOURCE_DATASET = Path.parse("./sourceDataset");
	static final Path FEED = Path.parse("./feed");
	static final Path CADENCE = Path.parse("./cadence");
	static final Path LICENCE = Path.parse("./licenceTerms");
	static final Path REDISTRIBUTION = Path.parse("./redistribution");
	static final Path ENTITLED = Path.parse("./entitledApplications");
	static final Path RENEWAL = Path.parse("./licenceRenewal");
	static final Path COST_OWNER = Path.parse("./costOwner");
	static final Path CODE_PATTERN = Path.parse("./codePattern");
	static final Path CODE_NEXT = Path.parse("./codeNext");
	static final Path LAST_SYNC = Path.parse("./lastSync");
	static final Path LAST_SYNC_RESULT = Path.parse("./lastSyncResult");
	static final Path SIMULATION = Path.parse("./simulation");
	static final Path HIERARCHY_FIELD = Path.parse("./hierarchy");

	static final Path DOMAIN_FIELD = Path.parse("./domain");
	static final Path CODE = Path.parse("./code");
	static final Path LANGUAGE = Path.parse("./language");
	static final Path GOLDEN = Path.parse("./golden");
	static final Path PARENT_CODE = Path.parse("./parentCode");
	static final Path SYNONYMS = Path.parse("./synonyms");
	static final Path HUB_KEY = Path.parse("./hubKey");
	static final Path STATUS_LIFECYCLE = Path.parse("./lifecycle/status");

	static final Path NAME = Path.parse("./name");
	static final Path TYPE = Path.parse("./type");
	static final Path REQUIRED = Path.parse("./required");
	static final Path HUB_FIELD = Path.parse("./hubField");
	static final Path ATTRIBUTE_FIELD = Path.parse("./attribute");
	static final Path VALUE = Path.parse("./value");

	static final Path SOURCE_CODE = Path.parse("./sourceCode");
	static final Path SOURCE_LABEL = Path.parse("./sourceLabel");
	static final Path STATUS = Path.parse("./status");
	static final Path REFERENCE_VALUE_FIELD = Path.parse("./referenceValue");
	static final Path PROPOSED_VALUE = Path.parse("./proposedValue");
	static final Path METHOD = Path.parse("./method");
	static final Path CONFIDENCE = Path.parse("./confidence");
	static final Path CANDIDATES = Path.parse("./candidates");
	static final Path APPROVED_BY = Path.parse("./approvedBy");
	static final Path APPROVED_AT = Path.parse("./approvedAt");
	static final Path FIRST_SEEN = Path.parse("./firstSeen");
	static final Path LAST_SEEN = Path.parse("./lastSeen");
	static final Path OCCURRENCES = Path.parse("./occurrences");
	static final Path NOTE = Path.parse("./note");

	private XwPaths()
	{
	}

	static Path table(final String pName)
	{
		return Path.parse("/root/" + pName);
	}

	/** True when the dataset's model has the crosswalk (module 1.4 or later). */
	public static boolean installed(final Adaptation pDataset)
	{
		return pDataset.getSchemaNode().getNode(XwPaths.table(XwPaths.APPLICATION_VALUE)) != null;
	}

	static Adaptation domain(final Adaptation pDataset, final String pId)
	{
		if (pId == null)
		{
			return null;
		}
		final AdaptationTable t = pDataset.getTable(XwPaths.table(XwPaths.DOMAIN));
		return t.lookupAdaptationByPrimaryKey(t.computePrimaryKey(new Object[] { pId }));
	}

	static Adaptation value(final Adaptation pDataset, final String pDomain, final String pCode)
	{
		if (pDomain == null || pCode == null)
		{
			return null;
		}
		final AdaptationTable t = pDataset.getTable(XwPaths.table(XwPaths.REFERENCE_VALUE));
		return t.lookupAdaptationByPrimaryKey(t.computePrimaryKey(new Object[] { pDomain, pCode }));
	}

	/** The foreign key value of a reference value: its primary key as EBX formats it. */
	static String valueKey(final Adaptation pDataset, final String pDomain, final String pCode)
	{
		final AdaptationTable t = pDataset.getTable(XwPaths.table(XwPaths.REFERENCE_VALUE));
		return t.computePrimaryKey(new Object[] { pDomain, pCode }).format();
	}

	/** The code part of a reference value's foreign key ("CNTRY|US" → "US"). */
	static String codeOf(final Adaptation pDataset, final String pKey)
	{
		if (pKey == null || pKey.isEmpty())
		{
			return null;
		}
		final AdaptationTable t = pDataset.getTable(XwPaths.table(XwPaths.REFERENCE_VALUE));
		final Adaptation r = t.lookupAdaptationByPrimaryKey(PrimaryKey.parseString(pKey));
		return r == null ? pKey.substring(pKey.indexOf('|') + 1) : r.getString(XwPaths.CODE);
	}
}
