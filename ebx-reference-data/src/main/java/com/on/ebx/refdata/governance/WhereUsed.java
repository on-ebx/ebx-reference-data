package com.on.ebx.refdata.governance;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.schema.relationships.ReverseRelationship;
import com.orchestranetworks.schema.relationships.ReverseRelationshipInterDataset;
import com.orchestranetworks.schema.relationships.ReverseRelationshipIntraDataset;
import com.orchestranetworks.schema.relationships.ReverseRelationshipResult;
import com.orchestranetworks.schema.relationships.ReverseRelationshipResultInDataspace;
import com.orchestranetworks.schema.relationships.ReverseRelationshipResultsInterDataset;
import com.orchestranetworks.service.Session;

/**
 * Where a record is used: every record that points at it through a foreign key, in the hub itself and in every other
 * dataset of the repository whose model references the hub (a party model's country, a product's unit…). Built on EBX's
 * own reverse relationships, so it follows the data model as it is, including models deployed after this module.
 * <p>
 * Two readings:
 * <ul>
 * <li>{@link #count(Adaptation)}: every reference, whoever may see it. The delete guard uses it: a record somebody cannot
 * see still holds the reference.</li>
 * <li>{@link #of(Adaptation, Session, Locale, int)}: what the user may see, per referring table and field, with a sample
 * of records; references the user may not see are counted, not listed.</li>
 * </ul>
 */
public final class WhereUsed
{
	/** One referring table and field. */
	public static final class Usage
	{
		public final String dataspace;
		public final String dataset;
		public final String table;
		public final String tablePath;
		public final String tableLabel;
		public final String field;
		public final String fieldLabel;
		public int count;
		public int visible;
		public final List<Map<String, Object>> sample = new ArrayList<Map<String, Object>>();
		/** Every dataspace this usage was found in (the same dataset is often open in several child dataspaces). */
		public final List<String> dataspaces = new ArrayList<String>();

		Usage(final String pDataspace, final String pDataset, final AdaptationTable pTable, final SchemaNode pField, final Locale pLocale)
		{
			this.dataspace = pDataspace;
			this.dataset = pDataset;
			this.tablePath = pTable.getTablePath().format();
			this.table = pTable.getTablePath().getLastStep().format();
			this.tableLabel = pTable.getTableNode().getLabel(pLocale);
			this.field = pField == null ? null : pField.getPathInAdaptation().format().replaceFirst("^/", "").replaceFirst("^\\./", "");
			this.fieldLabel = pField == null ? null : pField.getLabel(pLocale);
		}
	}

	private WhereUsed()
	{
	}

	/** Every reference to the record, permissions ignored. */
	public static int count(final Adaptation pRecord)
	{
		int total = 0;
		for (final Usage usage : WhereUsed.scan(pRecord, null, Locale.ENGLISH, 0))
		{
			total += usage.count;
		}
		return total;
	}

	/** The references as JSON: {count, visible, hidden, usages:[{dataspace, dataset, table, field, count, visible, records:[...]}]}. */
	public static Map<String, Object> of(final Adaptation pRecord, final Session pSession, final Locale pLocale, final int pSample)
	{
		final List<Usage> usages = WhereUsed.group(WhereUsed.scan(pRecord, pSession, pLocale, pSample), pRecord.getHome().getKey().getName());
		int count = 0;
		int visible = 0;
		final List<Object> list = new ArrayList<Object>();
		for (final Usage u : usages)
		{
			count += u.count;
			visible += u.visible;
			final Map<String, Object> one = new LinkedHashMap<String, Object>();
			one.put("dataspace", u.dataspace);
			one.put("dataspaces", u.dataspaces);
			one.put("dataset", u.dataset);
			one.put("table", u.table);
			one.put("tablePath", u.tablePath);
			one.put("tableLabel", u.tableLabel);
			one.put("field", u.field);
			one.put("fieldLabel", u.fieldLabel);
			one.put("count", Integer.valueOf(u.count));
			one.put("visible", Integer.valueOf(u.visible));
			one.put("records", u.sample);
			list.add(one);
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("table", pRecord.getContainerTable().getTablePath().getLastStep().format());
		out.put("key", pRecord.getOccurrencePrimaryKey().format());
		out.put("label", pRecord.getLabelOrName(pLocale));
		out.put("count", Integer.valueOf(count));
		out.put("visible", Integer.valueOf(visible));
		out.put("hidden", Integer.valueOf(count - visible));
		out.put("deletable", Boolean.valueOf(count == 0));
		out.put("usages", list);
		return out;
	}

	/**
	 * One row per dataset, table and field: the records of a dataset seen in several dataspaces (its child dataspaces
	 * inherit them) are counted once, as the most found in any one of them. The row shows the dataspace of the hub record
	 * when the usage is there, else the first dataspace found; {@code dataspaces} lists them all.
	 */
	static List<Usage> group(final List<Usage> pUsages, final String pHome)
	{
		final Map<String, Usage> rows = new LinkedHashMap<String, Usage>();
		for (final Usage u : pUsages)
		{
			final String key = u.dataset + "|" + u.tablePath + "|" + u.field;
			final Usage row = rows.get(key);
			if (row == null)
			{
				u.dataspaces.add(u.dataspace);
				rows.put(key, u);
				continue;
			}
			// the hub's own dataspace wins, then the dataspace with the most records
			final boolean replace = !pHome.equals(row.dataspace) && (pHome.equals(u.dataspace) || u.count > row.count);
			if (replace)
			{
				u.dataspaces.addAll(row.dataspaces);
				u.dataspaces.add(u.dataspace);
				rows.put(key, u);
			}
			else
			{
				row.dataspaces.add(u.dataspace);
			}
		}
		return new ArrayList<Usage>(rows.values());
	}

	/** One sentence for a refusal or a workflow description. */
	public static String summary(final Adaptation pRecord, final int pMaxTables)
	{
		final List<Usage> usages = WhereUsed.group(WhereUsed.scan(pRecord, null, Locale.ENGLISH, 0), pRecord.getHome().getKey().getName());
		int total = 0;
		final StringBuilder parts = new StringBuilder();
		int shown = 0;
		for (final Usage u : usages)
		{
			total += u.count;
			if (shown < pMaxTables)
			{
				parts.append(shown == 0 ? "" : ", ").append(u.count).append(" in ").append(u.tableLabel).append(" (").append(u.fieldLabel).append(')');
				if (!u.dataspace.equals(pRecord.getHome().getKey().getName()) || !u.dataset.equals(pRecord.getContainer().getAdaptationName().getStringName()))
				{
					parts.append(" of ").append(u.dataspace).append('/').append(u.dataset);
				}
				shown++;
			}
		}
		if (total == 0)
		{
			return "not used by any record";
		}
		return "used by " + total + " record" + (total == 1 ? "" : "s") + ": " + parts + (usages.size() > shown ? ", and " + (usages.size() - shown) + " more tables" : "");
	}

	static List<Usage> scan(final Adaptation pRecord, final Session pSession, final Locale pLocale, final int pSample)
	{
		final List<Usage> out = new ArrayList<Usage>();
		final SchemaNode tableNode = pRecord.getContainerTable().getTableNode();
		final Adaptation dataset = pRecord.getContainer();
		for (final ReverseRelationship relation : tableNode.getRelationships().getReverseRelationships())
		{
			final SchemaNode field = relation.getExplicitRelationship() == null ? null : relation.getExplicitRelationship().getOwnerNode();
			if (relation instanceof ReverseRelationshipIntraDataset)
			{
				final ReverseRelationshipResult result = ((ReverseRelationshipIntraDataset) relation).getReferringRecords(pRecord);
				WhereUsed.add(out, result, pRecord.getHome().getKey().getName(), dataset.getAdaptationName().getStringName(), field, pRecord, pSession,
					pLocale, pSample);
			}
			else if (relation instanceof ReverseRelationshipInterDataset)
			{
				final ReverseRelationshipResultsInterDataset results;
				try
				{
					results = ((ReverseRelationshipInterDataset) relation).getReferringRecords(pRecord);
				}
				catch (final Exception ex)
				{
					continue;
				}
				for (final ReverseRelationshipResultInDataspace inSpace : results.getResultsByDataspaces())
				{
					final com.onwbp.adaptation.AdaptationHome space = pRecord.getHome().getRepository().lookupHome(inSpace.getDataspaceKey());
					if (space == null || !space.isOpen())
					{
						continue;
					}
					for (final ReverseRelationshipResult result : inSpace.getResultByDatasets())
					{
						WhereUsed.add(out, result, inSpace.getDataspaceKey().getName(), result.getReferringTable().getContainerAdaptation().getAdaptationName()
							.getStringName(), field, pRecord, pSession, pLocale, pSample);
					}
				}
			}
		}
		return out;
	}

	private static void add(final List<Usage> pOut, final ReverseRelationshipResult pResult, final String pDataspace, final String pDataset,
		final SchemaNode pField, final Adaptation pTarget, final Session pSession, final Locale pLocale, final int pSample)
	{
		final RequestResult all;
		try
		{
			all = pResult.getResult();
		}
		catch (final Exception ex)
		{
			return;
		}
		try
		{
			final int count = all.getSize();
			if (count == 0)
			{
				return;
			}
			final Usage usage = new Usage(pDataspace, pDataset, pResult.getReferringTable(), pField, pLocale);
			usage.count = count;
			if (pSession == null)
			{
				usage.visible = count;
			}
			else
			{
				for (Adaptation row = all.nextAdaptation(); row != null; row = all.nextAdaptation())
				{
					if (pSession.getPermissions().getAdaptationAccessPermission(row).isHidden())
					{
						continue;
					}
					usage.visible++;
					if (usage.sample.size() < pSample)
					{
						final Map<String, Object> rec = new LinkedHashMap<String, Object>();
						rec.put("_key", row.getOccurrencePrimaryKey().format());
						rec.put("_label", row.getLabelOrName(pLocale));
						usage.sample.add(rec);
					}
				}
			}
			pOut.add(usage);
		}
		finally
		{
			all.close();
		}
	}
}
