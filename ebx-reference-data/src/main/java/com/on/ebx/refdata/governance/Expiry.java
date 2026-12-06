package com.on.ebx.refdata.governance;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;

/**
 * Retires the records whose end of validity ({@code lifecycle/validTo}) has passed and that are still Active. A record
 * with an end date announced in advance thus retires itself on that date, without a change request: the date itself was
 * approved. Run daily by {@link ExpiryScheduledTask}, or on demand (POST /v1/governance/expire, stewards).
 */
public final class Expiry
{
	private Expiry()
	{
	}

	static String today()
	{
		final SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
		f.setTimeZone(TimeZone.getDefault());
		return f.format(new Date());
	}

	/** The predicate of the records to retire on that day (yyyy-MM-dd). */
	static String predicate(final String pDay)
	{
		return "date-less-than(./lifecycle/validTo, '" + pDay + "') and (osd:is-null(./lifecycle/status) or ./lifecycle/status != 'Retired')";
	}

	/** Retires what has expired in the dataset; dryRun only counts. Answers per table the keys retired (at most 20 listed). */
	public static Map<String, Object> run(final Adaptation pDataset, final Session pSession, final boolean pDryRun) throws OperationException
	{
		if (!Governance.isSteward(pSession))
		{
			throw OperationException.createError("Only a reference data steward or an administrator retires expired records");
		}
		final String day = Expiry.today();
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		final Map<String, Object> tables = new LinkedHashMap<String, Object>();
		final List<Adaptation> todo = new ArrayList<Adaptation>();
		int total = 0;
		for (final SchemaNode node : pDataset.getSchemaNode().getNodeChildren())
		{
			for (final SchemaNode t : Expiry.tables(node))
			{
				final AdaptationTable table = pDataset.getTable(t.getPathInSchema());
				if (table.getTableOccurrenceRootNode().getNode(ChangeRequestPrepareBean.LIFECYCLE_STATUS) == null)
				{
					continue;
				}
				final List<String> keys = new ArrayList<String>();
				final RequestResult rr = table.createRequestResult(Expiry.predicate(day));
				try
				{
					for (Adaptation r; (r = rr.nextAdaptation()) != null;)
					{
						todo.add(r);
						if (keys.size() < 20)
						{
							keys.add(r.getOccurrencePrimaryKey().format());
						}
						total++;
					}
				}
				finally
				{
					rr.close();
				}
				if (!keys.isEmpty())
				{
					tables.put(t.getPathInSchema().format(), keys);
				}
			}
		}
		if (!pDryRun && !todo.isEmpty())
		{
			final Date now = new Date();
			final ProcedureResult done = ProgrammaticService.createForSession(pSession, pDataset.getHome()).execute(pProcedure -> {
				pProcedure.setAllPrivileges(true);
				for (final Adaptation r : todo)
				{
					final ValueContextForUpdate v = pProcedure.getContext(r.getAdaptationName());
					v.setValue("Retired", ChangeRequestPrepareBean.LIFECYCLE_STATUS);
					v.setValue("Retired automatically: validity ended " + Expiry.plain(r.get(Expiry.VALID_TO)) + " (" + now + ")", Expiry.NOTE);
					pProcedure.doModifyContent(r, v);
				}
			});
			if (done.hasFailed())
			{
				throw done.getException();
			}
		}
		out.put("day", day);
		out.put("dryRun", Boolean.valueOf(pDryRun));
		out.put(pDryRun ? "wouldRetire" : "retired", Integer.valueOf(total));
		out.put("tables", tables);
		return out;
	}

	static final com.orchestranetworks.schema.Path VALID_TO = com.orchestranetworks.schema.Path.parse("./lifecycle/validTo");
	static final com.orchestranetworks.schema.Path NOTE = com.orchestranetworks.schema.Path.parse("./lifecycle/changeNote");

	static String plain(final Object pDate)
	{
		if (!(pDate instanceof Date))
		{
			return String.valueOf(pDate);
		}
		return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format((Date) pDate);
	}

	private static List<SchemaNode> tables(final SchemaNode pNode)
	{
		final List<SchemaNode> out = new ArrayList<SchemaNode>();
		if (pNode.isTableNode())
		{
			out.add(pNode);
		}
		else if (pNode.isComplex())
		{
			for (final SchemaNode c : pNode.getNodeChildren())
			{
				out.addAll(Expiry.tables(c));
			}
		}
		return out;
	}
}
