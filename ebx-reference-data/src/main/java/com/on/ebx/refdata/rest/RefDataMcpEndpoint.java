package com.on.ebx.refdata.rest;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.OPTIONS;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import com.on.ebx.refdata.RefDataPaths;
import com.on.ebx.refdata.RefDataVersion;
import com.on.ebx.refdata.core.HubData;
import com.on.ebx.refdata.core.JsonOut;
import com.on.ebx.refdata.core.MiniJson;
import com.on.ebx.refdata.core.RefDataService;
import com.orchestranetworks.rest.inject.SessionContext;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Session;

/**
 * MCP server of the Reference Data Hub, {@code POST /ebx-reference-data/rest/mcp}: MCP over streamable HTTP (JSON-RPC
 * 2.0, one JSON answer per request, no server-sent events), authenticated like any EBX REST call. A custom module cannot
 * register a native EBX MCP server (only core and add-on modules may), hence this endpoint, built like the other ON EBX
 * accelerators' ones. The tools are those of the REST API, with the caller's permissions; a refresh is a dry run unless
 * the call says {@code dryRun: false} and {@code confirm: true}. Disabled with {@code -Debx.refdata.mcp=false}.
 */
@Path("/mcp")
@Produces(MediaType.APPLICATION_JSON)
public final class RefDataMcpEndpoint
{
	public static final String PROTOCOL_VERSION = "2025-06-18";
	static final int MAX_BODY = 256 * 1024;
	static final int MAX_BATCH = 20;
	/** The EBX kernel log, looked up on first use (keeps the class loadable without a running EBX, for the offline tests). */
	static LoggingCategory log()
	{
		return LoggingCategory.getKernel();
	}

	/** A tool: name, description, parameters (name, type, description, required). */
	static final class Tool
	{
		final String name;
		final String description;
		final String[][] params;
		final boolean readOnly;

		Tool(final String pName, final boolean pReadOnly, final String pDescription, final String[]... pParams)
		{
			this.name = pName;
			this.readOnly = pReadOnly;
			this.description = pDescription;
			this.params = pParams;
		}
	}

	static final List<Tool> TOOLS = Arrays.asList(
		new Tool("refdata_status", true, "Version of the Reference Data Hub module, whether it is installed, and the lookup types it knows."),
		new Tool("refdata_list_sources", true,
			"The data sources of the hub (ISO 3166/4217/639, GLEIF legal forms, ECB rates, ICD-10-CM, UCUM, FDA, PubChem, GS1…) with their publisher, licence, cadence, record count, last refresh and how they refresh."),
		new Tool("refdata_get_source", true, "One data source by id (e.g. ICD10CM, CURRENCIES).", new String[] { "id", "string", "Source id", "true" }),
		new Tool("refdata_refresh_source", false,
			"Refreshes one source from its publisher through the connector accelerator, as a background job. Dry run by default (reads the source, writes nothing). A real refresh needs dryRun=false AND confirm=true. Returns a job; follow it with refdata_get_job.",
			new String[] { "id", "string", "Source id", "true" }, new String[] { "dryRun", "boolean", "Simulate only (default true)", "false" },
			new String[] { "confirm", "boolean", "Must be true for a real refresh", "false" }),
		new Tool("refdata_get_job", true, "Progress and result of a refresh job.", new String[] { "jobId", "string", "Job id", "true" }),
		new Tool("refdata_list_tables", true, "The tables of the hub with their primary keys."),
		new Tool("refdata_search", true,
			"Searches a table by key or name (case-insensitive, contains). Returns a page of records and a 'next' cursor.",
			new String[] { "table", "string", "Table name, e.g. Country, Currency, Icd10Cm, UcumUnit, Substance, Product", "true" },
			new String[] { "query", "string", "Text to find (1-100 characters)", "false" }, new String[] { "after", "string", "The 'next' cursor of the previous page", "false" },
			new String[] { "limit", "integer", "Records per page, 1-200 (default 50)", "false" }),
		new Tool("refdata_get_record", true, "One record by primary key, with the labels of the records it references.",
			new String[] { "table", "string", "Table name", "true" }, new String[] { "key", "string", "Primary key", "true" }),
		new Tool("refdata_lookup", true,
			"Resolves a code: a country by alpha-2, alpha-3 or numeric code, a currency, a language, an ICD-10-CM code, a UCUM unit, a substance by name, CID or InChIKey, a package by NDC, GTIN or UPC, a GS1 AI…",
			new String[] { "type", "string", "country, subdivision, continent, currency, language, legalform, registrationauthority, icd10, ucum, dosageform, route, substance, product, package, gtin, gs1ai", "true" },
			new String[] { "code", "string", "The code", "true" }),
		new Tool("refdata_validate", true,
			"Checks a value: its format (GTIN and LEI check digits, ISO code shapes, NDC forms) and, where the hub has the list, that it exists.",
			new String[] { "type", "string", "country, subdivision, currency, language, icd10, ucum, gtin, lei, ndc, legalform", "true" },
			new String[] { "value", "string", "The value", "true" }),
		new Tool("refdata_hierarchy", true, "Ancestors and children of a code in a hierarchy (ICD-10-CM chapter > category > code).",
			new String[] { "key", "string", "Code, e.g. E11.9", "true" }, new String[] { "table", "string", "Table (default Icd10Cm)", "false" },
			new String[] { "children", "integer", "Children to list, 1-200 (default 100)", "false" }),
		new Tool("refdata_fx_convert", true, "Converts an amount with the ECB reference rates of the hub (latest rate on or before the date).",
			new String[] { "from", "string", "ISO 4217 code", "true" }, new String[] { "to", "string", "ISO 4217 code", "true" },
			new String[] { "amount", "string", "Decimal amount (default 1)", "false" }, new String[] { "date", "string", "yyyy-MM-dd (default: latest)", "false" }),
		new Tool("refdata_gs1_parse", true,
			"Parses a GS1 element string, (01)…(17)…(10)… or raw with GS separators, checks each value against its Application Identifier and the GTIN check digit, and finds the package.",
			new String[] { "data", "string", "The element string or barcode content", "true" }),
		new Tool("refdata_where_used", true,
			"Every record that uses a reference record through a foreign key, in the hub and in the other data models (customers' countries, products' units…), grouped by table and field. A record still used cannot be deleted.",
			new String[] { "table", "string", "Table name, e.g. Country", "true" }, new String[] { "key", "string", "Primary key, e.g. FR", "true" }),
		new Tool("refdata_request_change", false,
			"Starts a governed change request on a reference record: create, edit, retire or delete. Nothing changes until a reference data steward approves it; the requester then makes the change in the work item it receives. A deletion of a record still used is refused.",
			new String[] { "action", "string", "create, edit, retire or delete", "true" }, new String[] { "table", "string", "Table name", "true" },
			new String[] { "key", "string", "Primary key (not for create)", "false" }, new String[] { "reason", "string", "Why the change is needed", "true" }),
		new Tool("refdata_governance", true,
			"How the hub is governed here: whether the master dataspace is locked to stewards, the steward and requester roles, whether the change request workflow is published, and the caller's own rights."),
		new Tool("crosswalk_coverage", true,
			"The Reference Data Crosswalk: totals, categories, and a page of reference domains (country, currency, gender, marital status…) with the applications mapped to each, how much of each application's codes is mapped, proposed, unmapped or rejected, and missing translations.",
			new String[] { "category", "string", "Only this category", "false" }, new String[] { "q", "string", "Text in the domain id, label or standard", "false" },
			new String[] { "offset", "integer", "First domain (default 0)", "false" }, new String[] { "limit", "integer", "1-200 (default 25)", "false" }),
		new Tool("crosswalk_resolve", true,
			"What a code means. With an application domain (e.g. NWCRM_CNTRY): the approved reference value of that application's code, or why there is none yet. With a reference domain (e.g. CNTRY): the value any text stands for (code form, name, spelling, abbreviation), with a confidence. Returns the reference value's response attributes.",
			new String[] { "domain", "string", "Crosswalk domain id", "true" }, new String[] { "code", "string", "The code or text to resolve", "true" },
			new String[] { "lang", "string", "Language of the labels in the answer (ISO 639-1, e.g. fr); default the main label", "false" }),
		new Tool("crosswalk_translate", true,
			"Translates one application's code into another application's code (or into the reference code), through the approved crosswalk.",
			new String[] { "from", "string", "Application (or reference) domain of the code", "true" }, new String[] { "code", "string", "The code", "true" },
			new String[] { "to", "string", "Target application or reference domain", "true" },
			new String[] { "lang", "string", "Language of the labels in the answer (ISO 639-1)", "false" }),
		new Tool("crosswalk_lineage", true,
			"Lineage of one reference value: the hub record it comes from, every application code mapped (or proposed) to it with who approved it, and the connector mappings that load and publish it. Refused on sensitive domains.",
			new String[] { "domain", "string", "Reference domain id, e.g. CNTRY", "true" }, new String[] { "code", "string", "Reference code, e.g. US", "true" }),
		new Tool("crosswalk_review_queue", true,
			"Application codes waiting for a steward: proposals (with the proposed value, method and confidence) first, then codes matching found nothing for. Agents may read it and request a review; only a steward decides.",
			new String[] { "domain", "string", "Application domain (default: all)", "false" }, new String[] { "limit", "integer", "1-500 (default 50)", "false" }),
		new Tool("refdata_register_domain", false,
			"Asks to register a NEW reference data list (a crosswalk reference domain) for a steward's approval. scope: Global = the list as an external authority publishes it (ISO, GS1, a regulator), values only from the publisher through a hub table, needs publisher (and hubTable + hubCodeField when the hub loads it); Hybrid = a global list plus your organisation's own values, needs hubTable + hubCodeField, initialValues are the additions; Local = your organisation's own list, no hub table, initialValues are the list. Nothing exists until a steward other than you approves (refdata_decide_registration). Check crosswalk_coverage first: do not register a list that already exists.",
			new String[] { "domainId", "string", "Id of the new domain, e.g. INCOTERMS (letters, digits, _ . -)", "true" },
			new String[] { "label", "string", "Business name, e.g. Incoterms", "true" },
			new String[] { "scope", "string", "Global, Hybrid or Local", "true" },
			new String[] { "description", "string", "What the list is for (becomes its glossary definition)", "false" },
			new String[] { "category", "string", "Crosswalk category id, e.g. GEOGRAPHY", "false" },
			new String[] { "standard", "string", "The standard it follows, e.g. Incoterms 2020", "false" },
			new String[] { "publisher", "string", "Global/Hybrid: who publishes it, e.g. ICC", "false" },
			new String[] { "sourceUrl", "string", "Global/Hybrid: https address of the publisher's list", "false" },
			new String[] { "hubTable", "string", "Global/Hybrid: hub table of the global values, e.g. Country", "false" },
			new String[] { "hubCodeField", "string", "Field of hubTable holding the code, e.g. alpha2", "false" },
			new String[] { "hubLabelField", "string", "Field of hubTable holding the label, e.g. name", "false" },
			new String[] { "languages", "string", "ISO 639-1 codes, comma-separated; the first is the main label's (default en)", "false" },
			new String[] { "owner", "string", "Team or person who answers for the list", "false" },
			new String[] { "sensitive", "boolean", "The values describe people", "false" },
			new String[] { "initialValues", "string", "Local/Hybrid: one value per line, code|label|synonyms (synonyms comma-separated), at most 2,000", "false" },
			new String[] { "source", "string", "Where the values come from: Hub (a hub table), Subscription (a provider, loaded by a connector feed), Linked (a table of another dataset, e.g. your own module's list), Typed (default)", "false" },
			new String[] { "sourceDataspace", "string", "Linked/Subscription: dataspace of the table (default: the hub's)", "false" },
			new String[] { "sourceDataset", "string", "Linked/Subscription: dataset of the table, when it is not the hub", "false" },
			new String[] { "feed", "string", "Subscription: label of the connector feed that loads the provider's list (RefHub:...); the provider's key stays in the connector. Run refdata_simulate_feed first", "false" },
			new String[] { "cadence", "string", "Subscription: DAILY, WEEKLY, MONTHLY, QUARTERLY or ON_DEMAND", "false" },
			new String[] { "licenceTerms", "string", "Subscription: the licence in words", "false" },
			new String[] { "redistribution", "string", "Subscription: Allowed, Entitled (only entitledApplications) or Internal (never sent to applications)", "false" },
			new String[] { "entitledApplications", "string", "Subscription with Entitled: connector ids, comma-separated", "false" },
			new String[] { "licenceRenewal", "string", "Subscription: renewal date YYYY-MM-DD", "false" },
			new String[] { "costOwner", "string", "Subscription: who pays", "false" },
			new String[] { "codePattern", "string", "Local/Hybrid: pattern of generated codes, e.g. SEG-{0000}", "false" },
			new String[] { "reason", "string", "Why the list is needed", "true" }),
		new Tool("refdata_simulate_feed", true,
			"Reads a subscription's connector feed without writing anything: records read, new, to update, errors. A registration with source Subscription is only submitted when this shows 0 errors.",
			new String[] { "feed", "string", "Label of the connector feed, e.g. RefHub: Provider industry codes", "true" }),
		new Tool("crosswalk_add_value", false,
			"Adds a value to a Local or Hybrid reference domain (origin Local), with the caller's rights (stewards in the master). Without a code, the domain's code pattern generates the next one (e.g. SEG-0007).",
			new String[] { "domain", "string", "Reference domain id", "true" }, new String[] { "label", "string", "Label of the new value", "true" },
			new String[] { "code", "string", "Code (default: generated)", "false" }, new String[] { "parentCode", "string", "Parent value in the domain's hierarchy", "false" },
			new String[] { "synonyms", "string", "Other names, comma-separated", "false" }),
		new Tool("crosswalk_hierarchy", true,
			"A hierarchy of a reference domain as nodes {code, label, parent}: the default one (each value's parent) or an alternative one (e.g. sales regions over countries). at: a snapshot name, to see it as it was then. Also lists the domain's alternative hierarchies.",
			new String[] { "domain", "string", "Reference domain id", "true" }, new String[] { "hierarchy", "string", "Alternative hierarchy id (default: the values' own)", "false" },
			new String[] { "at", "string", "Snapshot name (see the hub page's hierarchy view)", "false" }),
		new Tool("crosswalk_move", false,
			"Moves a node of a hierarchy under another parent (empty parent: top), with the caller's rights (stewards in the master). In an alternative hierarchy, a code that is not a value is a grouping node and needs a label.",
			new String[] { "domain", "string", "Reference domain id", "true" }, new String[] { "code", "string", "The node to move", "true" },
			new String[] { "parent", "string", "Its new parent (omit: top level)", "false" }, new String[] { "hierarchy", "string", "Alternative hierarchy id (default: the values' own)", "false" },
			new String[] { "label", "string", "Grouping node's label", "false" }),
		new Tool("refdata_usage", true,
			"Who calls the Reference Data Hub, about which reference data, through which channel (REST, MCP, hub page), with how many refused or failed calls, over the last days; and the reference domains nobody called. Stewards and administrators.",
			new String[] { "days", "integer", "1-366 (default 30)", "false" },
			new String[] { "by", "string", "target (reference data), consumer, application, channel, operation or day (default target)", "false" }),
		new Tool("refdata_list_registrations", true,
			"Registrations of new reference data: who asked, the scope, the status (Submitted, Registered, Rejected, Blocked), who decided and why, and whether the caller may decide or withdraw each. With id: that one registration.",
			new String[] { "id", "string", "A registration id (REG-…)", "false" }, new String[] { "status", "string", "Submitted, Registered, Rejected or Blocked", "false" },
			new String[] { "limit", "integer", "1-200 (default 50)", "false" }),
		new Tool("refdata_decide_registration", false,
			"A reference data steward's decision on a submitted registration, with the caller's own rights: approve (the domain is created in the master and linked to the glossary) or reject (needs a note, read by the requester). The requester cannot approve their own registration (four eyes) but may reject it to withdraw it. Only decide when a human steward asked you to.",
			new String[] { "id", "string", "Registration id (REG-…)", "true" }, new String[] { "decision", "string", "approve or reject", "true" },
			new String[] { "note", "string", "Why (required to reject)", "false" }),
		new Tool("refdata_catalog_status", true,
			"Whether the hub is published to the Data Catalog: its source, how many hub tables are catalog assets, how many reference domains are glossary terms, and the domains still without a term. With table: that table's data quality gate (PASS, WARN, BLOCK) and why.",
			new String[] { "table", "string", "A hub table, e.g. Country: answer its quality gate", "false" }),
		new Tool("refdata_catalog_sync", false,
			"Publishes the hub to the Data Catalog (stewards): one asset per reference table, one approved glossary term per reference domain, linked back from the domain. Dry run unless dryRun=false AND confirm=true.",
			new String[] { "dryRun", "boolean", "Count only (default true)", "false" }, new String[] { "confirm", "boolean", "Must be true to write", "false" }),
		new Tool("crosswalk_distribute", false,
			"Sends a reference list (a reference domain's values with labels, synonyms, origin and attributes) to any target: a write operation of any connector of the connector accelerator (database, file, SaaS, another EBX). The catalog's data quality gate is checked first (BLOCK refuses). Dry run unless dryRun=false AND confirm=true.",
			new String[] { "domain", "string", "Reference domain id, e.g. CNTRY", "true" }, new String[] { "connector", "string", "Target connector id", "true" },
			new String[] { "operation", "string", "Write operation of that connector", "true" }, new String[] { "retired", "boolean", "Include retired values (default false)", "false" },
			new String[] { "dryRun", "boolean", "Build the document only (default true)", "false" }, new String[] { "confirm", "boolean", "Must be true to send", "false" }),
		new Tool("crosswalk_request_review", false,
			"Starts a governed change request to review an application domain's pending crosswalk proposals. Nothing is mapped until a steward approves.",
			new String[] { "domain", "string", "Application domain id", "true" }, new String[] { "reason", "string", "Why the review is needed", "true" }));

	private final SessionContext sessionContext;
	private final HttpServletRequest request;
	private final ServletContext servletContext;

	public RefDataMcpEndpoint(@Context final SessionContext pSessionContext, @Context final HttpServletRequest pRequest,
		@Context final ServletContext pServletContext)
	{
		this.sessionContext = pSessionContext;
		this.request = pRequest;
		this.servletContext = pServletContext;
	}

	static boolean enabled()
	{
		return !"false".equalsIgnoreCase(System.getProperty("ebx.refdata.mcp", "true").trim());
	}

	/** Streamable HTTP without server-sent events: GET and DELETE answer 405 so clients fall back to plain POST. */
	@GET
	@Produces(MediaType.WILDCARD)
	public Response get()
	{
		return RefDataMcpEndpoint.enabled() ? Response.status(405).header("Allow", "POST,OPTIONS").build() : Response.status(404).build();
	}

	@DELETE
	@Produces(MediaType.WILDCARD)
	public Response delete()
	{
		return this.get();
	}

	@OPTIONS
	@Produces(MediaType.WILDCARD)
	public Response options()
	{
		return Response.ok().header("Allow", "POST,OPTIONS").build();
	}

	@POST
	@Consumes({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
	public Response handle(@HeaderParam("Content-Length") final String pContentLength, final InputStream pBody)
	{
		if (!RefDataMcpEndpoint.enabled())
		{
			return Response.status(404).build();
		}
		final Session session = this.sessionContext.getSessionOrNull();
		if (session == null)
		{
			return RefDataResource.error(401, "Authentication required");
		}
		final Object message;
		try
		{
			if (pContentLength != null && pContentLength.matches("\\d{1,12}") && Long.parseLong(pContentLength) > RefDataMcpEndpoint.MAX_BODY)
			{
				return RefDataResource.error(413, "Request larger than " + RefDataMcpEndpoint.MAX_BODY + " bytes");
			}
			final byte[] bytes = RefDataMcpEndpoint.readBounded(pBody, RefDataMcpEndpoint.MAX_BODY);
			if (bytes == null)
			{
				return RefDataResource.error(413, "Request larger than " + RefDataMcpEndpoint.MAX_BODY + " bytes");
			}
			message = MiniJson.parse(new String(bytes, "UTF-8"));
		}
		catch (final IOException | IllegalArgumentException ex)
		{
			return Response.ok(JsonOut.write(RefDataMcpEndpoint.rpcError(null, -32700, "Parse error"))).build();
		}
		final RefDataService service = new RefDataService(this.sessionContext.getRepository(), session, this.sessionContext.getLocale(), null, null);
		if (message instanceof List)
		{
			final List<Object> batch = MiniJson.array(message);
			if (batch.size() > RefDataMcpEndpoint.MAX_BATCH)
			{
				return Response.ok(JsonOut.write(RefDataMcpEndpoint.rpcError(null, -32600, "Batch larger than " + RefDataMcpEndpoint.MAX_BATCH))).build();
			}
			final List<Object> answers = new ArrayList<Object>();
			for (final Object one : batch)
			{
				final Object answer = this.dispatch(MiniJson.object(one), service);
				if (answer != null)
				{
					answers.add(answer);
				}
			}
			return answers.isEmpty() ? Response.status(202).build() : Response.ok(JsonOut.write(answers)).build();
		}
		final Object answer = this.dispatch(MiniJson.object(message), service);
		return answer == null ? Response.status(202).build() : Response.ok(JsonOut.write(answer)).build();
	}

	Object dispatch(final Map<String, Object> pMessage, final RefDataService pService)
	{
		final Object id = pMessage.get("id");
		final String method = MiniJson.text(pMessage, "method");
		if (method == null || !"2.0".equals(pMessage.get("jsonrpc")))
		{
			return RefDataMcpEndpoint.rpcError(id, -32600, "Invalid request");
		}
		if (!pMessage.containsKey("id"))
		{
			return null; // a notification (notifications/initialized…) gets no answer
		}
		switch (method)
		{
		case "initialize":
		{
			final Map<String, Object> result = new LinkedHashMap<String, Object>();
			result.put("protocolVersion", RefDataMcpEndpoint.PROTOCOL_VERSION);
			final Map<String, Object> capabilities = new LinkedHashMap<String, Object>();
			capabilities.put("tools", new LinkedHashMap<String, Object>());
			result.put("capabilities", capabilities);
			final Map<String, Object> info = new LinkedHashMap<String, Object>();
			info.put("name", RefDataPaths.MODULE);
			info.put("version", RefDataVersion.VERSION);
			result.put("serverInfo", info);
			result.put("instructions",
				"Reference data governed in EBX: ISO countries, currencies and languages, ECB rates, GLEIF legal forms, ICD-10-CM, UCUM, FDA dosage forms and products, PubChem substances, GS1. Start with refdata_list_sources or refdata_lookup. Refreshes are dry runs unless confirmed. Changes to reference records go through refdata_request_change (approved by a steward); check refdata_where_used before proposing a deletion. A new reference list (Global, Hybrid or Local) is registered with refdata_register_domain and approved by a steward with refdata_decide_registration.");
			return RefDataMcpEndpoint.rpcResult(id, result);
		}
		case "ping":
			return RefDataMcpEndpoint.rpcResult(id, new LinkedHashMap<String, Object>());
		case "tools/list":
		{
			final List<Object> tools = new ArrayList<Object>();
			for (final Tool tool : RefDataMcpEndpoint.TOOLS)
			{
				tools.add(RefDataMcpEndpoint.toolJson(tool));
			}
			final Map<String, Object> result = new LinkedHashMap<String, Object>();
			result.put("tools", tools);
			return RefDataMcpEndpoint.rpcResult(id, result);
		}
		case "tools/call":
		{
			final Map<String, Object> params = MiniJson.object(pMessage.get("params"));
			final String name = MiniJson.text(params, "name");
			final Map<String, Object> args = MiniJson.object(params.get("arguments"));
			Tool tool = null;
			for (final Tool t : RefDataMcpEndpoint.TOOLS)
			{
				if (t.name.equals(name))
				{
					tool = t;
				}
			}
			if (tool == null)
			{
				return RefDataMcpEndpoint.rpcError(id, -32602, "Unknown tool");
			}
			for (final String[] param : tool.params)
			{
				if ("true".equals(param[3]) && MiniJson.text(args, param[0]) == null)
				{
					return RefDataMcpEndpoint.rpcResult(id, RefDataMcpEndpoint.toolResult("Missing argument: " + param[0], true));
				}
			}
			final long started = System.nanoTime();
			int status = 200;
			try
			{
				return RefDataMcpEndpoint.rpcResult(id, RefDataMcpEndpoint.toolResult(JsonOut.write(this.call(tool.name, args, pService)), false));
			}
			catch (final HubData.Refused ex)
			{
				status = ex.status;
				return RefDataMcpEndpoint.rpcResult(id, RefDataMcpEndpoint.toolResult(ex.getMessage() + " (" + ex.status + ")", true));
			}
			catch (final jakarta.ws.rs.NotAuthorizedException ex)
			{
				status = 401;
				return RefDataMcpEndpoint.rpcResult(id, RefDataMcpEndpoint.toolResult("Authentication required", true));
			}
			catch (final RuntimeException ex)
			{
				status = 500;
				RefDataMcpEndpoint.log().error("[refdata] MCP tool " + tool.name + " failed", ex);
				return RefDataMcpEndpoint.rpcResult(id, RefDataMcpEndpoint.toolResult("Internal error; see the EBX log", true));
			}
			finally
			{
				this.measure(tool.name, args, status, started);
			}
		}
		default:
			return RefDataMcpEndpoint.rpcError(id, -32601, "Method not found");
		}
	}

	/** Counts the tool call in the usage statistics (who, which tool, about which reference data, result, time). */
	private void measure(final String pTool, final Map<String, Object> pArgs, final int pStatus, final long pStarted)
	{
		try
		{
			String user = null;
			try
			{
				final com.orchestranetworks.service.Session session = this.sessionContext.getSession();
				user = session == null || session.getUserReference() == null ? null : session.getUserReference().getUserId();
			}
			catch (final RuntimeException ex)
			{
				// not authenticated: counted as anonymous
			}
			String target = null;
			for (final String name : new String[] { "domain", "table", "type", "domainId" })
			{
				if (target == null)
				{
					target = MiniJson.text(pArgs, name);
				}
			}
			final String application = this.request == null ? null : this.request.getHeader(UsageFilter.HEADER);
			com.on.ebx.refdata.core.Usage.record(new com.on.ebx.refdata.core.Usage.Event(new java.util.Date(), user,
				application == null ? "MCP client" : application, com.on.ebx.refdata.core.Usage.CHANNEL_MCP, pTool, target, pStatus,
				(int) ((System.nanoTime() - pStarted) / 1000000L)));
		}
		catch (final RuntimeException ex)
		{
			// measuring never breaks the answer
		}
	}

	private Object call(final String pTool, final Map<String, Object> pArgs, final RefDataService pService)
	{
		final String a = MiniJson.text(pArgs, "id");
		switch (pTool)
		{
		case "refdata_status":
			return pService.status();
		case "refdata_list_sources":
			return pService.sources();
		case "refdata_get_source":
			return pService.source(a);
		case "refdata_refresh_source":
		{
			final boolean dryRun = !Boolean.FALSE.equals(pArgs.get("dryRun"));
			if (!dryRun && !Boolean.TRUE.equals(pArgs.get("confirm")))
			{
				throw new HubData.Refused(400, "A real refresh changes reference data: call again with dryRun=false and confirm=true");
			}
			final RefDataResource resource = new RefDataResource(this.sessionContext, this.request, this.servletContext);
			return pService.refresh(a, dryRun, resource.credentials(), resource.localBase(), resource.seedKeys(a));
		}
		case "refdata_get_job":
			return pService.job(MiniJson.text(pArgs, "jobId"));
		case "refdata_list_tables":
			return pService.tables();
		case "refdata_search":
			return pService.records(MiniJson.text(pArgs, "table"), MiniJson.text(pArgs, "query"), MiniJson.text(pArgs, "after"),
				RefDataMcpEndpoint.integer(pArgs.get("limit")));
		case "refdata_get_record":
			return pService.record(MiniJson.text(pArgs, "table"), MiniJson.text(pArgs, "key"));
		case "refdata_lookup":
			return pService.lookup(MiniJson.text(pArgs, "type"), MiniJson.text(pArgs, "code"));
		case "refdata_validate":
			return pService.validate(MiniJson.text(pArgs, "type"), MiniJson.text(pArgs, "value"));
		case "refdata_hierarchy":
			return pService.hierarchy(MiniJson.text(pArgs, "table"), MiniJson.text(pArgs, "key"), RefDataMcpEndpoint.integer(pArgs.get("children")));
		case "refdata_fx_convert":
			return pService.convert(MiniJson.text(pArgs, "from"), MiniJson.text(pArgs, "to"), MiniJson.text(pArgs, "amount"), MiniJson.text(pArgs, "date"));
		case "refdata_gs1_parse":
			return pService.gs1(MiniJson.text(pArgs, "data"));
		case "refdata_where_used":
			return pService.whereUsed(MiniJson.text(pArgs, "table"), MiniJson.text(pArgs, "key"));
		case "refdata_request_change":
			return pService.requestChange(MiniJson.text(pArgs, "action"), MiniJson.text(pArgs, "table"), MiniJson.text(pArgs, "key"),
				MiniJson.text(pArgs, "reason"), null);
		case "refdata_governance":
			return pService.governance();
		case "crosswalk_coverage":
		{
			final Integer offset = RefDataMcpEndpoint.integer(pArgs.get("offset"));
			final Integer limit = RefDataMcpEndpoint.integer(pArgs.get("limit"));
			return pService.crosswalk().overview(MiniJson.text(pArgs, "category"), MiniJson.text(pArgs, "q"), offset == null ? 0 : offset.intValue(),
				limit == null ? 25 : limit.intValue());
		}
		case "crosswalk_resolve":
			return pService.crosswalk().language(MiniJson.text(pArgs, "lang")).resolve(MiniJson.text(pArgs, "domain"), MiniJson.text(pArgs, "code"));
		case "crosswalk_translate":
			return pService.crosswalk().language(MiniJson.text(pArgs, "lang")).translate(MiniJson.text(pArgs, "from"), MiniJson.text(pArgs, "code"),
				MiniJson.text(pArgs, "to"));
		case "crosswalk_lineage":
		{
			final com.on.ebx.refdata.crosswalk.Crosswalk xw = pService.crosswalk();
			if (xw.sensitive(MiniJson.text(pArgs, "domain")))
			{
				throw new HubData.Refused(403, MiniJson.text(pArgs, "domain") + " describes people: its lineage is shown in EBX only, to those allowed to read it");
			}
			return xw.lineage(MiniJson.text(pArgs, "domain"), MiniJson.text(pArgs, "code"));
		}
		case "crosswalk_review_queue":
		{
			final Integer limit = RefDataMcpEndpoint.integer(pArgs.get("limit"));
			return pService.crosswalk().queue(MiniJson.text(pArgs, "domain"), limit == null ? 50 : limit.intValue());
		}
		case "refdata_register_domain":
			return pService.registerDomain(pArgs, "MCP");
		case "refdata_list_registrations":
		{
			if (MiniJson.text(pArgs, "id") != null)
			{
				return pService.registration(MiniJson.text(pArgs, "id"));
			}
			final Integer limit = RefDataMcpEndpoint.integer(pArgs.get("limit"));
			return pService.registrations(MiniJson.text(pArgs, "status"), limit == null ? 50 : limit.intValue());
		}
		case "refdata_decide_registration":
			return pService.decideRegistration(MiniJson.text(pArgs, "id"), MiniJson.text(pArgs, "decision"), MiniJson.text(pArgs, "note"));
		case "refdata_catalog_status":
			return MiniJson.text(pArgs, "table") == null ? pService.catalogStatus() : pService.catalogGate(MiniJson.text(pArgs, "table"));
		case "crosswalk_distribute":
		{
			final boolean send = !MiniJson.bool(pArgs, "dryRun", true) && MiniJson.bool(pArgs, "confirm", false);
			return pService.crosswalk().distribute(MiniJson.text(pArgs, "domain"), MiniJson.text(pArgs, "connector"), MiniJson.text(pArgs, "operation"),
				MiniJson.bool(pArgs, "retired", false), !send);
		}
		case "refdata_catalog_sync":
		{
			final boolean write = !MiniJson.bool(pArgs, "dryRun", true) && MiniJson.bool(pArgs, "confirm", false);
			return pService.catalogSync(!write, null);
		}
		case "crosswalk_request_review":
			return pService.requestReview(MiniJson.text(pArgs, "domain"), MiniJson.text(pArgs, "reason"), null);
		case "refdata_simulate_feed":
			return com.on.ebx.refdata.crosswalk.Registrations.simulate(pService.session(), MiniJson.text(pArgs, "feed"));
		case "crosswalk_add_value":
			return pService.crosswalk().addValue(MiniJson.text(pArgs, "domain"), MiniJson.text(pArgs, "code"), MiniJson.text(pArgs, "label"),
				MiniJson.text(pArgs, "parentCode"), MiniJson.text(pArgs, "synonyms"));
		case "crosswalk_hierarchy":
		{
			final com.on.ebx.refdata.crosswalk.Crosswalk xw = pService.crosswalk();
			if (xw.sensitive(MiniJson.text(pArgs, "domain")))
			{
				throw new HubData.Refused(403, MiniJson.text(pArgs, "domain") + " describes people: its values are shown in EBX only");
			}
			final String h = MiniJson.text(pArgs, "hierarchy");
			return xw.hierarchy(MiniJson.text(pArgs, "domain"), h == null || "default".equals(h) ? null : h, MiniJson.text(pArgs, "at"));
		}
		case "crosswalk_move":
		{
			final String h = MiniJson.text(pArgs, "hierarchy");
			return pService.crosswalk().move(MiniJson.text(pArgs, "domain"), h == null || "default".equals(h) ? null : h, MiniJson.text(pArgs, "code"),
				MiniJson.text(pArgs, "parent"), MiniJson.text(pArgs, "label"), null);
		}
		case "refdata_usage":
		{
			final String days = MiniJson.text(pArgs, "days");
			int d = 30;
			try
			{
				d = days == null ? 30 : Integer.parseInt(days);
			}
			catch (final NumberFormatException ex)
			{
				d = 30;
			}
			return pService.usage(d, MiniJson.text(pArgs, "by"), 20);
		}
		default:
			throw new HubData.Refused(400, "Unknown tool");
		}
	}

	static Integer integer(final Object pValue)
	{
		if (pValue instanceof Number)
		{
			return Integer.valueOf(((Number) pValue).intValue());
		}
		if (pValue instanceof String && ((String) pValue).matches("\\d{1,6}"))
		{
			return Integer.valueOf((String) pValue);
		}
		return null;
	}

	static Map<String, Object> toolJson(final Tool pTool)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("name", pTool.name);
		out.put("description", pTool.description);
		final Map<String, Object> schema = new LinkedHashMap<String, Object>();
		schema.put("type", "object");
		final Map<String, Object> properties = new LinkedHashMap<String, Object>();
		final List<Object> required = new ArrayList<Object>();
		for (final String[] param : pTool.params)
		{
			final Map<String, Object> p = new LinkedHashMap<String, Object>();
			p.put("type", param[1]);
			p.put("description", param[2]);
			properties.put(param[0], p);
			if ("true".equals(param[3]))
			{
				required.add(param[0]);
			}
		}
		schema.put("properties", properties);
		schema.put("required", required);
		out.put("inputSchema", schema);
		final Map<String, Object> annotations = new LinkedHashMap<String, Object>();
		annotations.put("readOnlyHint", Boolean.valueOf(pTool.readOnly));
		annotations.put("destructiveHint", Boolean.FALSE);
		annotations.put("openWorldHint", Boolean.valueOf(!pTool.readOnly));
		out.put("annotations", annotations);
		return out;
	}

	static Map<String, Object> toolResult(final String pText, final boolean pError)
	{
		final Map<String, Object> content = new LinkedHashMap<String, Object>();
		content.put("type", "text");
		content.put("text", pText);
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("content", Arrays.asList((Object) content));
		out.put("isError", Boolean.valueOf(pError));
		return out;
	}

	static Map<String, Object> rpcResult(final Object pId, final Object pResult)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("jsonrpc", "2.0");
		out.put("id", pId);
		out.put("result", pResult);
		return out;
	}

	static Map<String, Object> rpcError(final Object pId, final int pCode, final String pMessage)
	{
		final Map<String, Object> error = new LinkedHashMap<String, Object>();
		error.put("code", Integer.valueOf(pCode));
		error.put("message", pMessage);
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("jsonrpc", "2.0");
		out.put("id", pId);
		out.put("error", error);
		return out;
	}

	/** Reads at most {@code pMax} bytes; null when the body is larger. */
	static byte[] readBounded(final InputStream pInput, final int pMax) throws IOException
	{
		if (pInput == null)
		{
			return new byte[0];
		}
		final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		final byte[] buffer = new byte[8192];
		int total = 0;
		for (int n = pInput.read(buffer); n > 0; n = pInput.read(buffer))
		{
			total += n;
			if (total > pMax)
			{
				return null;
			}
			out.write(buffer, 0, n);
		}
		return out.toByteArray();
	}
}
