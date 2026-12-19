package com.on.ebx.refdata.insight;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestResult;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.addon.dpra.ChartType;
import com.orchestranetworks.addon.dpra.DPRAException;
import com.orchestranetworks.addon.dpra.OperationsFactory;
import com.orchestranetworks.addon.dpra.function.FunctionDefinition;
import com.orchestranetworks.addon.dpra.function.FunctionDefinitionRegistry;
import com.orchestranetworks.addon.dpra.function.InputDefinition;
import com.orchestranetworks.addon.dpra.function.OutputDefinition;
import com.orchestranetworks.addon.dpra.function.chart.AxisConfig;
import com.orchestranetworks.addon.dpra.function.chart.ChartConfigForFunction;
import com.orchestranetworks.addon.dpra.function.execution.FunctionExecutionOnTable;
import com.orchestranetworks.addon.dpra.function.execution.context.ExecutionContextOnTable;
import com.orchestranetworks.addon.dpra.function.execution.result.FunctionResult;
import com.orchestranetworks.addon.dpra.function.execution.result.ValueSequence;
import com.orchestranetworks.addon.dpra.indicator.IndicatorExecution;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.Session;

/**
 * The Insight function "[RefHub] Calls", on the usage table {@code UsageDaily}: the calls (or the refused calls, the
 * errors, the average time) of the last N days, per consumer, application, channel, operation or reference data, the
 * top M first. It honours the indicator's filter and the caller's permissions. Loaded only when the add-on is present
 * ({@link Insight}).
 */
final class UsageFunction
{
	static final String CODE = UsageFunctionNames.CODE;
	static final String IN_GROUP = "groupBy";
	static final String IN_MEASURE = "measure";
	static final String IN_DAYS = "days";
	static final String IN_TOP = "top";
	static final String OUT_NAME = "name";
	static final String OUT_VALUE = "value";
	static final List<String> GROUPS = java.util.Arrays.asList("consumer", "application", "channel", "operation", "target");

	private UsageFunction()
	{
	}

	/** The add-on can save functions once it has started. */
	static boolean ready()
	{
		try
		{
			final java.lang.reflect.Field instance = com.orchestranetworks.addon.dpra.DPRAConfigDataAccessor.class.getDeclaredField("instance");
			instance.setAccessible(true);
			return instance.get(null) != null;
		}
		catch (final ReflectiveOperationException | RuntimeException ex)
		{
			return true; // cannot tell: try
		}
	}

	static void register()
	{
		final FunctionDefinition definition = FunctionDefinition.onTable(UsageFunction.CODE)
			.withLabel(UserMessage.createInfo("Reference Data Hub: calls"))
			.withDescription(UserMessage.createInfo(
				"Calls to the Reference Data Hub (REST API, MCP server, hub page) over the last days, per consumer, application, channel, operation or reference data. Use it on the table Usage: daily totals."))
			.withInputs(
				InputDefinition.forString(UsageFunction.IN_GROUP, UserMessage.createInfo("Group by"),
					UserMessage.createInfo("consumer, application, channel, operation or target (the reference data)"), "target"),
				InputDefinition.forString(UsageFunction.IN_MEASURE, UserMessage.createInfo("Measure"),
					UserMessage.createInfo("calls, refused, errors or averageMs"), "calls"),
				InputDefinition.forInteger(UsageFunction.IN_DAYS, UserMessage.createInfo("Days"), UserMessage.createInfo("How many days back"), 30),
				InputDefinition.forInteger(UsageFunction.IN_TOP, UserMessage.createInfo("Top"), UserMessage.createInfo("How many groups"), 10))
			.withOutputs(OutputDefinition.forString(UsageFunction.OUT_NAME, UserMessage.createInfo("Name"), UserMessage.createInfo("The group")),
				OutputDefinition.forInteger(UsageFunction.OUT_VALUE, UserMessage.createInfo("Value"), UserMessage.createInfo("The measure")))
			.withFilter()
			.onExecution(new Execution())
			.build();
		FunctionDefinitionRegistry.register(definition, ChartConfigForFunction.newBuilder(AxisConfig.outputValueAsCategory(UsageFunction.OUT_NAME, UsageFunction.OUT_VALUE))
			.setDefaultChartType(ChartType.BAR)
			.addOtherChartTypes(ChartType.COLUMN, ChartType.DONUT)
			.build());
	}

	static Map<String, Object> execute(final Session pSession, final String pIndicatorId)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("indicator", pIndicatorId);
		try
		{
			final IndicatorExecution execution = OperationsFactory.getInstance().getIndicatorOperations(pSession).execute(pIndicatorId);
			out.put("execution", execution == null ? null : execution.getIndicatorExecutionId());
			out.put("results", execution == null ? Integer.valueOf(0) : Integer.valueOf(execution.getIndicatorExecutionResults().size()));
		}
		catch (final DPRAException ex)
		{
			out.put("error", ex.getMessage(Locale.ENGLISH));
		}
		catch (final RuntimeException ex)
		{
			out.put("error", String.valueOf(ex));
		}
		return out;
	}

	static final class Execution implements FunctionExecutionOnTable
	{
		@Override
		public FunctionResult execute(final ExecutionContextOnTable pContext) throws DPRAException
		{
			final String group = UsageFunction.text(pContext.getInputValue(UsageFunction.IN_GROUP), "target");
			final String measure = UsageFunction.text(pContext.getInputValue(UsageFunction.IN_MEASURE), "calls");
			if (!UsageFunction.GROUPS.contains(group))
			{
				throw new DPRAException("Group by: one of " + UsageFunction.GROUPS);
			}
			if (!java.util.Arrays.asList("calls", "refused", "errors", "averageMs").contains(measure))
			{
				throw new DPRAException("Measure: calls, refused, errors or averageMs");
			}
			final int days = Math.max(1, Math.min(366, UsageFunction.number(pContext.getInputValue(UsageFunction.IN_DAYS), 30)));
			final int top = Math.max(1, Math.min(100, UsageFunction.number(pContext.getInputValue(UsageFunction.IN_TOP), 10)));
			final AdaptationTable table = pContext.getCurrentTable();
			if (table.getTableNode().getNode(Path.parse("./calls")) == null || table.getTableNode().getNode(Path.parse("./" + group)) == null)
			{
				throw new DPRAException("Use this function on the table Usage: daily totals (RefHubUsage / UsageDaily)");
			}
			final Calendar from = Calendar.getInstance();
			from.add(Calendar.DAY_OF_MONTH, -days);
			String predicate = "date-greater-than(./day, '" + new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(from.getTime()) + "')";
			final String filter = pContext.getXpathFilterPredicate();
			if (filter != null && !filter.trim().isEmpty())
			{
				predicate = "(" + predicate + ") and (" + filter + ")";
			}
			final Request request = table.createRequest();
			request.setXPathFilter(predicate);
			pContext.applyPermissionRules(request);
			final Map<String, long[]> totals = new HashMap<String, long[]>();
			final RequestResult result = request.execute();
			try
			{
				Adaptation row;
				while ((row = result.nextAdaptation()) != null)
				{
					final String key = UsageFunction.text(row.getString(Path.parse("./" + group)), "-");
					final long[] t = totals.computeIfAbsent(key, k -> new long[4]);
					t[0] += UsageFunction.value(row, "calls");
					t[1] += UsageFunction.value(row, "refused");
					t[2] += UsageFunction.value(row, "errors");
					t[3] += UsageFunction.value(row, "totalMs");
				}
			}
			finally
			{
				result.close();
			}
			final List<Map.Entry<String, Long>> ranked = new ArrayList<Map.Entry<String, Long>>();
			for (final Map.Entry<String, long[]> entry : totals.entrySet())
			{
				final long[] t = entry.getValue();
				final long v = "calls".equals(measure) ? t[0] : "refused".equals(measure) ? t[1] : "errors".equals(measure) ? t[2] : t[0] == 0 ? 0 : t[3] / t[0];
				ranked.add(new java.util.AbstractMap.SimpleEntry<String, Long>(entry.getKey(), Long.valueOf(v)));
			}
			Collections.sort(ranked, (a, b) -> Long.compare(b.getValue().longValue(), a.getValue().longValue()));
			final FunctionResult out = FunctionResult.newInstance();
			for (final Map.Entry<String, Long> entry : ranked.subList(0, Math.min(top, ranked.size())))
			{
				final ValueSequence sequence = pContext.newValueSequence();
				sequence.set(UsageFunction.OUT_NAME, entry.getKey());
				sequence.set(UsageFunction.OUT_VALUE, Integer.valueOf((int) Math.min(Integer.MAX_VALUE, entry.getValue().longValue())));
				out.addSequence(sequence);
			}
			return out;
		}
	}

	static long value(final Adaptation pRow, final String pField)
	{
		final Object value = pRow.get(Path.parse("./" + pField));
		return value instanceof Number ? ((Number) value).longValue() : 0L;
	}

	static String text(final String pValue, final String pDefault)
	{
		return pValue == null || pValue.trim().isEmpty() ? pDefault : pValue.trim();
	}

	static int number(final String pValue, final int pDefault)
	{
		try
		{
			return pValue == null ? pDefault : Integer.parseInt(pValue.trim());
		}
		catch (final NumberFormatException ex)
		{
			return pDefault;
		}
	}
}
