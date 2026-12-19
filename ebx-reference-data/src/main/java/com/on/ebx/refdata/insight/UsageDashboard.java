package com.on.ebx.refdata.insight;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestResult;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.ImportSpec;
import com.orchestranetworks.service.ImportSpecMode;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;

/**
 * Installs the Insight dashboard "Reference Data Hub usage" on the usage dataset: two assets (the usage tables), seven
 * indicators of the function "[RefHub] Calls", the dashboard, its two sections and seven tiles.
 *
 * <p>
 * The Insight configuration dataset accepts records only from the add-on's own services (its tables refuse inserts
 * through the REST data services, also to administrators), so this writes them the way those services do: one XML
 * import, with all privileges, in the add-on's configuration dataset. It is for administrators only, writes only the
 * fixed ids below (prefix {@code 7ef10000-0e1d-4c0a-9a01-}), never deletes, and can run again: it updates what it added.
 * </p>
 */
public final class UsageDashboard
{
	static final String DPRA_DATASPACE = "ebx-addon-dpra-configuration";
	static final String DPRA_DATASET = "ebx-addon-dpra-configuration";

	static final String TABLE_TYPE = "f89e668f-f415-4747-bbe0-6b839021060c";
	static final String ON_DEMAND = "5f45a8e1-c972-4068-9ea1-7f6690388319";
	static final String SCHEDULE = "df55c4a6-a610-4dea-9c9c-dbe3b92d63d0";
	static final String DAILY = "9d70ee0a-d645-42bb-9c20-2b015dc92abe";
	static final String NO_PERIOD = "184b4b84-d4fd-4496-b37b-ea20abbeaac9";
	static final String BAR = "e80e1d72-622c-4210-ae5a-b721b505aae6";
	static final String COLUMN = "59c0ddef-d3f1-4852-a52b-4648cc76abd8";
	static final String DONUT = "3297d6d7-84c7-4d81-a79f-6bec53359a9d";
	static final String LARGE = "2d06cbda-0a42-11ec-9a03-0242ac130003";
	static final String SMALL = "2eac57fe-0a40-11ec-9a03-0242ac130003";

	static final String ID = "7ef10000-0e1d-4c0a-9a01-";
	static final String ASSET_DAILY = ID + "00000000a001";
	static final String ASSET_EVENT = ID + "00000000a002";
	static final String DASHBOARD = ID + "00000000d001";
	static final String SECTION_CALLS = ID + "00000000e001";
	static final String SECTION_QUALITY = ID + "00000000e002";

	/** Start of the daily schedule (xs:dateTime): tomorrow at 06:00, server time. */
	static String start()
	{
		return java.time.LocalDate.now().plusDays(1).atTime(6, 0).toString() + ":00.000";
	}

	/** id suffix, label, description, groupBy, measure, section, order. */
	static final String[][] INDICATORS = {
		{ "b001", "Calls per reference data", "Calls of the last 30 days per reference domain or hub table", "target", "calls", SECTION_CALLS, "0" },
		{ "b002", "Calls per consumer", "Calls of the last 30 days per EBX login", "consumer", "calls", SECTION_CALLS, "1" },
		{ "b003", "Calls per application", "Calls of the last 30 days per calling application (X-RefHub-Consumer)", "application", "calls", SECTION_CALLS, "2" },
		{ "b004", "Calls per channel", "REST API, MCP server or hub page, last 30 days", "channel", "calls", SECTION_CALLS, "3" },
		{ "b005", "Refused calls per reference data", "Calls answered 4xx (refused, not found, not allowed), last 30 days", "target", "refused", SECTION_QUALITY, "0" },
		{ "b006", "Failed calls per operation", "Calls answered 5xx, last 30 days", "operation", "errors", SECTION_QUALITY, "1" },
		{ "b007", "Average time per operation (ms)", "Average answer time of each endpoint or MCP tool, last 30 days", "operation", "averageMs", SECTION_QUALITY, "2" } };

	private UsageDashboard()
	{
	}

	public static java.util.List<String> indicatorIds()
	{
		final java.util.List<String> ids = new java.util.ArrayList<String>();
		for (final String[] row : UsageDashboard.INDICATORS)
		{
			ids.add(UsageDashboard.ID + "00000000" + row[0]);
		}
		return ids;
	}

	/** Writes the dashboard (administrators only) and answers what was written. */
	public static Map<String, Object> install(final Repository pRepository, final Session pSession, final String pUsageDataspace,
		final String pUsageDataset, final String pStewardRole)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		if (!pSession.isUserInRole(Profile.ADMINISTRATOR))
		{
			throw new SecurityException("Installing the Insight usage dashboard is for administrators");
		}
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(UsageDashboard.DPRA_DATASPACE));
		final Adaptation config = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(UsageDashboard.DPRA_DATASET));
		if (config == null)
		{
			throw new IllegalStateException("The Insight configuration dataset " + UsageDashboard.DPRA_DATASET + " does not exist on this server");
		}
		final String functionId = UsageDashboard.functionId(config);
		if (functionId == null)
		{
			throw new IllegalStateException("The function " + UsageFunctionNames.CODE + " is not registered yet; it registers itself a minute after EBX starts");
		}
		final String xml = UsageDashboard.xml(functionId, pUsageDataspace, pUsageDataset, pStewardRole);
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, home).execute(pContext -> {
			pContext.setAllPrivileges(true);
			final ImportSpec spec = new ImportSpec();
			spec.setTargetAdaptation(config);
			spec.setImportMode(ImportSpecMode.UPDATE_OR_INSERT);
			spec.setSourceStream(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
			spec.setCloseStreamWhenFinished(true);
			pContext.doImport(spec);
		});
		if (result.hasFailed())
		{
			throw new IllegalStateException("Insight import failed: " + result.getException());
		}
		out.put("function", functionId);
		out.put("assets", Integer.valueOf(2));
		out.put("indicators", UsageDashboard.indicatorIds());
		out.put("dashboard", UsageDashboard.DASHBOARD);
		out.put("sections", Integer.valueOf(2));
		out.put("tiles", Integer.valueOf(UsageDashboard.INDICATORS.length));
		return out;
	}

	static String functionId(final Adaptation pConfig)
	{
		final AdaptationTable functions = pConfig.getTable(Path.parse("/root/Function"));
		final Request request = functions.createRequest();
		request.setXPathFilter("./code='" + UsageFunctionNames.CODE.replace("'", "''") + "'");
		final RequestResult rows = request.execute();
		try
		{
			final Adaptation row = rows.nextAdaptation();
			return row == null ? null : row.getString(Path.parse("./id"));
		}
		finally
		{
			rows.close();
		}
	}

	/** The import document: the dataset's XML form, only the records of the hub (no other record is touched). */
	static String xml(final String pFunctionId, final String pUsageDataspace, final String pUsageDataset, final String pStewardRole)
	{
		final StringBuilder x = new StringBuilder(16000);
		x.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<root>\n");
		UsageDashboard.asset(x, UsageDashboard.ASSET_DAILY, pUsageDataspace, pUsageDataset, "/root/UsageDaily");
		UsageDashboard.asset(x, UsageDashboard.ASSET_EVENT, pUsageDataspace, pUsageDataset, "/root/UsageEvent");
		for (final String[] row : UsageDashboard.INDICATORS)
		{
			x.append(" <Indicator>");
			UsageDashboard.el(x, "id", UsageDashboard.ID + "00000000" + row[0]);
			UsageDashboard.el(x, "function", pFunctionId);
			UsageDashboard.el(x, "asset", UsageDashboard.ASSET_DAILY);
			UsageDashboard.el(x, "status", "ACTIVE");
			UsageDashboard.label(x, "labelDescription", row[1], row[2]);
			final String[][] params = { { "groupBy", row[3] }, { "measure", row[4] }, { "days", "30" }, { "top", "10" } };
			for (final String[] p : params)
			{
				x.append("<inputParameters>");
				UsageDashboard.el(x, "name", p[0]);
				UsageDashboard.el(x, "values", p[1]);
				x.append("</inputParameters>");
			}
			x.append("<executionOption>");
			UsageDashboard.el(x, "computationFrequencies", UsageDashboard.ON_DEMAND);
			UsageDashboard.el(x, "computationFrequencies", UsageDashboard.SCHEDULE);
			// Insight requires a start for a scheduled indicator: the next day at 06:00, in the server's time zone
			UsageDashboard.el(x, "startDate", UsageDashboard.start());
			UsageDashboard.el(x, "periodicity", UsageDashboard.DAILY);
			UsageDashboard.el(x, "time", "06:00:00");
			x.append("</executionOption>");
			UsageDashboard.el(x, "computationPeriodicity", UsageDashboard.NO_PERIOD);
			x.append("</Indicator>\n");
		}
		x.append(" <DashboardConfiguration>\n  <Dashboard>");
		UsageDashboard.el(x, "id", UsageDashboard.DASHBOARD);
		UsageDashboard.label(x, "labelDescription", "Reference Data Hub usage",
			"Who calls the Reference Data Hub, about which reference data, through which channel, with what result");
		x.append("<permission>");
		UsageDashboard.el(x, "owners", "Badministrator");
		if (pStewardRole != null && pStewardRole.matches("[A-Za-z0-9_.\\-]{1,64}"))
		{
			UsageDashboard.el(x, "viewers", "R" + pStewardRole);
		}
		x.append("</permission></Dashboard>\n");
		final String[][] sections = { { UsageDashboard.SECTION_CALLS, "Calls", "0" }, { UsageDashboard.SECTION_QUALITY, "Refusals, failures and time", "1" } };
		for (final String[] s : sections)
		{
			x.append("  <Section>");
			UsageDashboard.el(x, "id", s[0]);
			UsageDashboard.label(x, "label", s[1], null);
			UsageDashboard.el(x, "dashboard", UsageDashboard.DASHBOARD);
			UsageDashboard.el(x, "order", s[2]);
			x.append("</Section>\n");
		}
		for (final String[] row : UsageDashboard.INDICATORS)
		{
			x.append("  <Tile>");
			UsageDashboard.el(x, "id", UsageDashboard.ID + "00000000c" + row[0].substring(1));
			UsageDashboard.label(x, "labelDescription", row[1], row[2]);
			UsageDashboard.el(x, "section", row[5]);
			x.append("<indicatorGroups>");
			UsageDashboard.el(x, "indicator", UsageDashboard.ID + "00000000" + row[0]);
			UsageDashboard.el(x, "availableDisplayModes", UsageDashboard.BAR);
			UsageDashboard.el(x, "availableDisplayModes", UsageDashboard.COLUMN);
			UsageDashboard.el(x, "availableDisplayModes", UsageDashboard.DONUT);
			UsageDashboard.el(x, "defaultDisplayMode", "channel".equals(row[3]) ? UsageDashboard.DONUT : UsageDashboard.BAR);
			x.append("</indicatorGroups>");
			UsageDashboard.el(x, "size", "0".equals(row[6]) ? UsageDashboard.LARGE : UsageDashboard.SMALL);
			UsageDashboard.el(x, "order", row[6]);
			x.append("</Tile>\n");
		}
		x.append(" </DashboardConfiguration>\n</root>\n");
		return x.toString();
	}

	private static void asset(final StringBuilder x, final String pId, final String pDataspace, final String pDataset, final String pTable)
	{
		x.append(" <Asset>");
		UsageDashboard.el(x, "id", pId);
		UsageDashboard.el(x, "assetType", UsageDashboard.TABLE_TYPE);
		UsageDashboard.el(x, "dataspace", "B" + pDataspace);
		UsageDashboard.el(x, "dataset", pDataset);
		UsageDashboard.el(x, "table", pTable);
		x.append("</Asset>\n");
	}

	private static void label(final StringBuilder x, final String pElement, final String pLabel, final String pDescription)
	{
		x.append('<').append(pElement).append("><localizedDocumentations>");
		UsageDashboard.el(x, "locale", "en-US");
		UsageDashboard.el(x, "label", pLabel);
		if (pDescription != null)
		{
			UsageDashboard.el(x, "description", pDescription);
		}
		x.append("</localizedDocumentations></").append(pElement).append('>');
	}

	private static void el(final StringBuilder x, final String pName, final String pValue)
	{
		x.append('<').append(pName).append('>').append(UsageDashboard.escape(pValue)).append("</").append(pName).append('>');
	}

	static String escape(final String pValue)
	{
		return pValue.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
	}
}
