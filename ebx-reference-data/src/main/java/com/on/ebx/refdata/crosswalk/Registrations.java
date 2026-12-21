package com.on.ebx.refdata.crosswalk;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import com.on.ebx.refdata.RefDataPaths;
import com.on.ebx.refdata.core.HubData;
import com.on.ebx.refdata.core.MiniJson;
import com.on.ebx.refdata.governance.FourEyesUserTask;
import com.on.ebx.refdata.governance.Governance;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.adaptation.Request;
import com.onwbp.adaptation.RequestResult;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.interactions.SessionInteraction;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.schema.SchemaNode;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;
import com.orchestranetworks.workflow.ProcessInstanceKey;
import com.orchestranetworks.workflow.ProcessLauncher;
import com.orchestranetworks.workflow.ProcessLauncherResult;
import com.orchestranetworks.workflow.PublishedProcessKey;
import com.orchestranetworks.workflow.UserTask;
import com.orchestranetworks.workflow.WorkflowEngine;

/**
 * Governed registration of a new reference domain, Global, Hybrid or Local, by a person (hub page, EBX inbox) or an AI
 * agent (REST, MCP), with the same rules for both:
 * <ol>
 * <li>{@link #submit}: checks the proposal, records it in {@code XwRegistration} (status Submitted) and starts the
 * workflow {@value #WORKFLOW} with the caller's session;</li>
 * <li>the workflow builds the domain, its initial values and, for a hub-backed domain, its synchronised global values in a
 * dataspace of its own ({@code RefDataReg-<process>}), then offers <i>Approve the registration</i> to the reference data
 * stewards with EBX's comparison against the master;</li>
 * <li>{@link #decide} (or the inbox): a steward other than the requester approves (the domain is merged into the master
 * and the registration marked Registered) or rejects with a reason (Rejected; the master is untouched).</li>
 * </ol>
 * The registration table is written by this module only ({@link RegistrationTrigger}): it is the audit trail of who asked,
 * through which channel, who decided and why.
 */
public final class Registrations
{
	public static final String WORKFLOW = "RefDataRegistration";
	public static final List<String> SCOPES = Arrays.asList("Global", "Hybrid", "Local");
	static final Pattern ID = Pattern.compile("[A-Za-z][A-Za-z0-9_.\\-]{1,63}");
	static final Pattern VALUE_CODE = Pattern.compile("[^\"'<>\\\\|\\p{Cntrl}]{1,128}");
	static final Pattern FIELD = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}(/[A-Za-z_][A-Za-z0-9_]{0,63})?");
	static final int MAX_VALUES = 2_000;
	/** Crosswalk tables, the hub's configuration and the source registry: never the global list of a domain. */
	static final Set<String> NOT_A_LIST = new LinkedHashSet<String>(Arrays.asList("ReferenceSource", "XwCategory", "XwDomain", "XwReferenceValue",
		"XwValueLabel", "XwAttribute", "XwAttributeValue", "XwApplicationValue", "XwRegistration"));

	static final Path DOMAIN_ID = Path.parse("./domainId");
	static final Path REASON = Path.parse("./reason");
	static final Path INITIAL_VALUES = Path.parse("./initialValues");
	static final Path REG_STATUS = Path.parse("./status");
	static final Path REQUESTER = Path.parse("./requester");
	static final Path CHANNEL = Path.parse("./channel");
	static final Path SUBMITTED_AT = Path.parse("./submittedAt");
	static final Path DECIDED_BY = Path.parse("./decidedBy");
	static final Path DECIDED_AT = Path.parse("./decidedAt");
	static final Path DECISION_NOTE = Path.parse("./decisionNote");
	static final Path PROCESS = Path.parse("./processInstance");
	static final Path OUTCOME = Path.parse("./outcome");

	/** The fields of a proposal, in the order they are shown and copied to the domain. */
	static final String[] TEXT_FIELDS = { "label", "category", "description", "standard", "publisher", "sourceUrl", "hubTable", "hubCodeField",
		"hubLabelField", "hubAltFields", "languages", "owner", "source", "sourceDataspace", "sourceDataset", "feed", "cadence", "licenceTerms",
		"redistribution", "entitledApplications", "costOwner", "codePattern" };

	/** Set around this module's own writes to the registration table: any other write is refused. */
	private static final ThreadLocal<Boolean> WRITING = new ThreadLocal<Boolean>();
	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	private Registrations()
	{
	}

	static boolean writing()
	{
		return Boolean.TRUE.equals(Registrations.WRITING.get());
	}

	// ------------------------------------------------------------------ checks

	/** A proposal as posted: {domainId, label, scope, …, initialValues: "code|label|synonyms\n…" or [{code,label,synonyms}]}. */
	static Map<String, String> proposal(final Map<String, Object> pBody)
	{
		final Map<String, String> p = new LinkedHashMap<String, String>();
		p.put("domainId", Registrations.trim(MiniJson.text(pBody, "domainId")));
		p.put("scope", Registrations.trim(MiniJson.text(pBody, "scope")));
		for (final String f : Registrations.TEXT_FIELDS)
		{
			p.put(f, Registrations.trim(MiniJson.text(pBody, f)));
		}
		if (p.get("hubTable") != null && p.get("hubTable").startsWith("/root/"))
		{
			p.put("hubTable", p.get("hubTable").substring("/root/".length()));
		}
		p.put("sensitive", String.valueOf(MiniJson.bool(pBody, "sensitive", false)));
		p.put("licenceRenewal", Registrations.trim(MiniJson.text(pBody, "licenceRenewal")));
		p.put("reason", Registrations.trim(MiniJson.text(pBody, "reason")));
		final Object values = pBody.get("initialValues");
		if (values instanceof List)
		{
			final StringBuilder lines = new StringBuilder();
			for (final Object o : (List<?>) values)
			{
				final Map<String, Object> v = o instanceof Map ? MiniJson.object(o) : null;
				final String line = v == null ? String.valueOf(o)
					: Registrations.nz(MiniJson.text(v, "code")) + "|" + Registrations.nz(MiniJson.text(v, "label")) + "|" + Registrations.nz(MiniJson.text(v, "synonyms"));
				lines.append(line.replace('\n', ' ')).append('\n');
			}
			p.put("initialValues", Registrations.trim(lines.toString()));
		}
		else
		{
			p.put("initialValues", Registrations.trim(MiniJson.text(pBody, "initialValues")));
		}
		return p;
	}

	/** code|label|synonyms per line; blank lines skipped. */
	static List<String[]> values(final String pLines)
	{
		return Registrations.values(pLines, null);
	}

	/**
	 * The initial values; with a code pattern (e.g. CH-{000}) a line without "|" is a label alone and gets the next
	 * generated code (CH-001, CH-002…), while "code|label" lines keep their code.
	 */
	static List<String[]> values(final String pLines, final String pCodePattern)
	{
		final boolean generate = pCodePattern != null && CodePattern.valid(pCodePattern);
		long next = 1L;
		final List<String[]> out = new ArrayList<String[]>();
		if (pLines == null)
		{
			return out;
		}
		for (final String raw : pLines.split("\\r?\\n"))
		{
			final String line = raw.trim();
			if (line.isEmpty())
			{
				continue;
			}
			if (generate && line.indexOf('|') < 0)
			{
				out.add(new String[] { CodePattern.format(pCodePattern, next++), line, "" });
				continue;
			}
			final String[] parts = line.split("\\|", 3);
			final String code = parts[0].trim();
			final String label = parts.length > 1 && !parts[1].trim().isEmpty() ? parts[1].trim() : code;
			final String synonyms = parts.length > 2 ? parts[2].trim() : "";
			out.add(new String[] { code, label, synonyms });
		}
		return out;
	}

	/** Every reason the proposal cannot be registered (empty: it can). The prepare step runs the same checks again. */
	static List<String> problems(final Adaptation pDataset, final Map<String, String> p, final String pIgnoreRegistration)
	{
		final List<String> out = new ArrayList<String>();
		final String id = p.get("domainId");
		final String scope = p.get("scope");
		final String hub = p.get("hubTable");
		if (id == null || !Registrations.ID.matcher(id).matches())
		{
			out.add("domainId: 2 to 64 letters, digits, _ . or -, starting with a letter (e.g. INCOTERMS)");
		}
		else
		{
			if (XwPaths.domain(pDataset, id) != null)
			{
				out.add("A domain " + id + " already exists: request a change to it instead");
			}
			final AdaptationTable regs = pDataset.getTable(XwPaths.table(XwPaths.REGISTRATION));
			final Request pending = regs.createRequest();
			pending.setXPathFilter("./domainId='" + id + "' and ./status='Submitted'");
			final RequestResult r = pending.execute();
			try
			{
				for (Adaptation a = r.nextAdaptation(); a != null; a = r.nextAdaptation())
				{
					if (!a.getString(Path.parse("./id")).equals(pIgnoreRegistration))
					{
						out.add(id + " is already waiting for approval (" + a.getString(Path.parse("./id")) + ")");
						break;
					}
				}
			}
			finally
			{
				r.close();
			}
		}
		if (p.get("label") == null || p.get("label").length() > 200)
		{
			out.add("label: required, 200 characters at most");
		}
		if (scope == null || !Registrations.SCOPES.contains(scope))
		{
			out.add("scope: Global (the publisher's list), Hybrid (a global list plus your own values) or Local (your own list)");
		}
		for (final String f : new String[] { "description", "reason" })
		{
			if (p.get(f) != null && p.get(f).length() > 4000)
			{
				out.add(f + ": 4,000 characters at most");
			}
		}
		for (final String f : new String[] { "standard", "publisher", "sourceUrl", "owner", "hubAltFields" })
		{
			if (p.get(f) != null && p.get(f).length() > 500)
			{
				out.add(f + ": 500 characters at most");
			}
		}
		if (p.get("sourceUrl") != null && !p.get("sourceUrl").matches("https?://[^\\s\"'<>]+"))
		{
			out.add("sourceUrl: an http or https address");
		}
		if (p.get("category") != null)
		{
			final AdaptationTable cats = pDataset.getTable(XwPaths.table(XwPaths.CATEGORY));
			if (!Registrations.ID.matcher(p.get("category")).matches()
				|| cats.lookupAdaptationByPrimaryKey(cats.computePrimaryKey(new Object[] { p.get("category") })) == null)
			{
				out.add("category: no crosswalk category " + p.get("category"));
			}
		}
		final String languages = p.get("languages");
		if (languages != null && !languages.replace(" ", "").matches(CrosswalkTrigger.LANGUAGE + "(," + CrosswalkTrigger.LANGUAGE + ")*"))
		{
			out.add("languages: ISO 639-1 codes separated by commas, e.g. en,fr");
		}
		final String source = p.get("source") == null ? (hub == null ? "Typed" : "Hub") : p.get("source");
		final boolean elsewhere = p.get("sourceDataset") != null && !p.get("sourceDataset").equals(pDataset.getAdaptationName().getStringName());
		if (!Arrays.asList("Hub", "Subscription", "Linked", "Typed").contains(source))
		{
			out.add("source: Hub (a hub table), Subscription (a provider, loaded by a connector feed), Linked (a table of another dataset) or Typed");
		}
		if ("Linked".equals(source) && (!elsewhere || hub == null || p.get("hubCodeField") == null))
		{
			out.add("A Linked list stays in its own dataset: name sourceDataset (and sourceDataspace when it is not the hub's), the table (hubTable) and its code field (hubCodeField)");
		}
		if ("Subscription".equals(source))
		{
			if (!"Global".equals(scope) && !"Hybrid".equals(scope))
			{
				out.add("A subscription is a provider's list: scope Global, or Hybrid to add your own values to it");
			}
			if (p.get("feed") == null)
			{
				out.add("feed: the connector accelerator feed (RefHub:...) that loads the provider's list; its key or password stays in the connector");
			}
			if (p.get("publisher") == null)
			{
				out.add("publisher: the provider of the subscription");
			}
			if (p.get("redistribution") == null || !Subscriptions.REDISTRIBUTION.contains(p.get("redistribution")))
			{
				out.add("redistribution: what the licence allows: Allowed (any application), Entitled (the applications named) or Internal (EBX only)");
			}
			if ("Entitled".equals(p.get("redistribution")) && p.get("entitledApplications") == null)
			{
				out.add("entitledApplications: the applications the licence covers, separated by commas");
			}
		}
		if (p.get("cadence") != null && !Subscriptions.CADENCES.contains(p.get("cadence")))
		{
			out.add("cadence: DAILY, WEEKLY, MONTHLY, QUARTERLY or ON_DEMAND");
		}
		if (p.get("codePattern") != null && !CodePattern.valid(p.get("codePattern")))
		{
			out.add("codePattern: letters, digits, - _ . and one {0}, {00}, {000}... for the number, e.g. SEG-{0000}");
		}
		if (p.get("codePattern") != null && "Global".equals(scope))
		{
			out.add("codePattern: a Global list takes its codes from the publisher");
		}
		for (final String f : new String[] { "licenceTerms", "entitledApplications", "costOwner", "feed" })
		{
			if (p.get(f) != null && p.get(f).length() > 2000)
			{
				out.add(f + ": 2,000 characters at most");
			}
		}
		if (p.get("licenceRenewal") != null && !p.get("licenceRenewal").matches("\\d{4}-\\d{2}-\\d{2}"))
		{
			out.add("licenceRenewal: a date, YYYY-MM-DD");
		}
		if ("Local".equals(scope) && hub != null && !elsewhere)
		{
			out.add("A Local list is your own: it has no hub table (choose Hybrid to extend a hub table with your own values, or Linked to index a table of your own module)");
		}
		if ("Hybrid".equals(scope) && hub == null && !"Subscription".equals(source))
		{
			out.add("A Hybrid list extends a global list: name the hub table its global values come from (hubTable, hubCodeField), or subscribe to it (source Subscription)");
		}
		if ("Global".equals(scope) && hub == null && p.get("publisher") == null)
		{
			out.add("A Global list follows its publisher: name the publisher, and the hub table when the hub already loads the list");
		}
		if ("Global".equals(scope) && !Registrations.values(p.get("initialValues")).isEmpty())
		{
			out.add("A Global list takes its values from the publisher only: leave initialValues empty (or choose Hybrid to add your own)");
		}
		if (hub != null && elsewhere)
		{
			final SchemaNode table = Checks2.linkedTable(pDataset, p.get("sourceDataspace"), p.get("sourceDataset"), hub);
			if (table == null)
			{
				out.add("No table " + hub + " in dataset " + p.get("sourceDataset") + (p.get("sourceDataspace") == null ? "" : " of dataspace " + p.get("sourceDataspace")));
			}
			else
			{
				for (final String f : new String[] { p.get("hubCodeField"), p.get("hubLabelField") })
				{
					if (f != null && (!Registrations.FIELD.matcher(f).matches() || table.getNode(Path.parse("./" + f)) == null))
					{
						out.add(hub + " has no field " + f);
					}
				}
			}
		}
		else if (hub != null)
		{
			final SchemaNode table = Checks2.table(pDataset, hub);
			if (table == null || Registrations.NOT_A_LIST.contains(hub) || RefDataPaths.CONFIG_TABLES.contains(hub))
			{
				out.add("hubTable: the hub has no reference table " + hub);
			}
			else
			{
				if (p.get("hubCodeField") == null)
				{
					out.add("hubCodeField: name the field of " + hub + " that holds the code");
				}
				final List<String> fields = new ArrayList<String>();
				fields.add(p.get("hubCodeField"));
				fields.add(p.get("hubLabelField"));
				if (p.get("hubAltFields") != null)
				{
					fields.addAll(Arrays.asList(p.get("hubAltFields").split("\\s*,\\s*")));
				}
				for (final String f : fields)
				{
					if (f != null && !f.isEmpty() && (!Registrations.FIELD.matcher(f).matches() || table.getNode(Path.parse("./" + f)) == null))
					{
						out.add(hub + " has no field " + f);
					}
				}
			}
		}
		final List<String[]> values = Registrations.values(p.get("initialValues"), p.get("codePattern"));
		if (values.size() > Registrations.MAX_VALUES)
		{
			out.add("initialValues: " + Registrations.MAX_VALUES + " values at most; load more after registration");
		}
		final Set<String> codes = new LinkedHashSet<String>();
		for (final String[] v : values)
		{
			if (!Registrations.VALUE_CODE.matcher(v[0]).matches())
			{
				out.add("initialValues: invalid code \"" + Registrations.cut(v[0]) + "\" (1 to 128 characters, no quotes, | or < >)");
				break;
			}
			if (v[1].length() > 200)
			{
				out.add("initialValues: the label of " + v[0] + " is longer than 200 characters");
				break;
			}
			if (!codes.add(v[0]))
			{
				out.add("initialValues: " + v[0] + " appears twice");
				break;
			}
		}
		return out;
	}

	/** Small helpers on the schema, kept apart so the checks read simply. */
	static final class Checks2
	{
		/** A table of another dataset (Linked, or a subscription's own dataset); the caller's read rights are checked when the values are indexed. */
		static SchemaNode linkedTable(final Adaptation pHub, final String pDataspace, final String pDataset, final String pTable)
		{
			if (pDataset == null || !pDataset.matches("[A-Za-z0-9_.\\-]{1,64}") || pDataspace != null && !pDataspace.matches("[A-Za-z0-9_.\\-]{1,64}")
				|| pTable == null || !pTable.matches("[A-Za-z_][A-Za-z0-9_]*(/[A-Za-z_][A-Za-z0-9_]*){0,3}"))
			{
				return null;
			}
			final com.onwbp.adaptation.AdaptationHome home = pDataspace == null ? pHub.getHome()
				: pHub.getHome().getRepository().lookupHome(com.orchestranetworks.instance.HomeKey.forBranchName(pDataspace));
			final Adaptation ds = home == null || !home.isOpen() ? null : home.findAdaptationOrNull(com.onwbp.adaptation.AdaptationName.forName(pDataset));
			final SchemaNode n = ds == null ? null : ds.getSchemaNode().getNode(Path.parse("/root/" + pTable));
			return n == null || !n.isTableNode() ? null : n.getTableOccurrenceRootNode();
		}

		static SchemaNode table(final Adaptation pDataset, final String pTable)
		{
			if (pTable == null || !com.on.ebx.refdata.core.Checks.matches(com.on.ebx.refdata.core.Checks.TABLE, pTable))
			{
				return null;
			}
			final SchemaNode n = pDataset.getSchemaNode().getNode(Path.parse("/root/" + pTable));
			return n == null || !n.isTableNode() ? null : n.getTableOccurrenceRootNode();
		}
	}

	// ------------------------------------------------------------------ submit

	/**
	 * Records the proposal and starts its workflow with the caller's session. Anybody who may read the hub may propose;
	 * approval is the control.
	 *
	 * @param pChannel Hub page, REST API or MCP
	 * @return the registration (id, status, processInstance, the url of the work item for a steward) and what happens next
	 */
	public static Map<String, Object> submit(final Session pSession, final Repository pRepository, final Locale pLocale, final HubData pHub,
		final Map<String, Object> pBody, final String pChannel, final String pUiBase)
	{
		final Adaptation dataset = pHub.dataset();
		if (dataset.getSchemaNode().getNode(XwPaths.table(XwPaths.REGISTRATION)) == null)
		{
			throw new HubData.Refused(404, "This hub's data model has no registrations: import the module's model (release 1.6 or later)");
		}
		final Map<String, String> p = Registrations.proposal(pBody);
		final List<String> problems = Registrations.problems(dataset, p, null);
		if (!problems.isEmpty())
		{
			throw new HubData.Refused(problems.get(0).contains("already") ? 409 : 400, String.join("; ", problems));
		}
		String simulation = null;
		if ("Subscription".equals(p.get("source")))
		{
			// the provider is read first (nothing written): a feed that fails or reports errors is not submitted
			final Map<String, Object> dry = Subscriptions.run(pSession, p.get("feed"), true);
			simulation = Subscriptions.summary(dry);
			if (Subscriptions.errors(dry) > 0 || "FAILED".equals(String.valueOf(dry.get("status"))))
			{
				throw new HubData.Refused(400, "The dry run of " + p.get("feed") + " must show 0 errors before the request is submitted: " + simulation);
			}
		}
		final String simulated = simulation;
		final WorkflowEngine engine = WorkflowEngine.getFromRepository(pRepository, pSession);
		final PublishedProcessKey published = PublishedProcessKey.forName(Registrations.WORKFLOW);
		final ProcessLauncher launcher;
		try
		{
			launcher = engine.getProcessLauncher(published);
		}
		catch (final RuntimeException ex)
		{
			throw new HubData.Refused(503, "The registration workflow is not published on this server: run Setup › Governance in the hub page");
		}
		if (!engine.isUserAuthorizedToLaunch(published))
		{
			throw new HubData.Refused(403, "You may not register reference data on this server: ask an administrator");
		}
		final String user = pSession.getUserReference().getUserId();
		final String id = Registrations.newId(dataset);
		final String channel = Arrays.asList("Hub page", "REST API", "MCP").contains(pChannel) ? pChannel : "REST API";
		Registrations.writeRegistration(pSession, dataset, id, pContext -> {
			final AdaptationTable regs = dataset.getTable(XwPaths.table(XwPaths.REGISTRATION));
			final ValueContextForUpdate v = pContext.getContextForNewOccurrence(regs);
			v.setValue(id, Path.parse("./id"));
			v.setValue(p.get("domainId"), Registrations.DOMAIN_ID);
			v.setValue(p.get("scope"), XwPaths.SCOPE);
			for (final String f : Registrations.TEXT_FIELDS)
			{
				v.setValue(p.get(f), Path.parse("./" + f));
			}
			v.setValue(Boolean.valueOf(p.get("sensitive")), XwPaths.SENSITIVE);
			v.setValue(Registrations.date(p.get("licenceRenewal")), XwPaths.RENEWAL);
			v.setValue(simulated, XwPaths.SIMULATION);
			v.setValue(p.get("initialValues"), Registrations.INITIAL_VALUES);
			v.setValue(p.get("reason"), Registrations.REASON);
			v.setValue("Submitted", Registrations.REG_STATUS);
			v.setValue(user, Registrations.REQUESTER);
			v.setValue(channel, Registrations.CHANNEL);
			v.setValue(new Date(), Registrations.SUBMITTED_AT);
			pContext.doCreateOccurrence(v, regs);
		});
		final String title = "Register " + p.get("scope") + " reference data " + p.get("domainId") + " (" + p.get("label") + ")";
		launcher.setLabel(UserMessage.createInfo(title));
		launcher.setDescription(UserMessage.createInfo((p.get("reason") == null ? "" : p.get("reason") + " · ") + "requested by " + user + " via " + channel));
		launcher.setInputParameter("registrationId", id);
		launcher.setInputParameter("dataspace", dataset.getHome().getKey().getName());
		launcher.setInputParameter("dataset", dataset.getAdaptationName().getStringName());
		launcher.setInputParameter("domainId", p.get("domainId"));
		launcher.setInputParameter("domainLabel", p.get("label"));
		launcher.setInputParameter("scope", p.get("scope"));
		launcher.setInputParameter("reason", p.get("reason") == null ? "" : p.get("reason"));
		launcher.setInputParameter("requester", user);
		launcher.setInputParameter("channel", channel);
		final ProcessLauncherResult result;
		try
		{
			result = launcher.launchProcessWithResult();
		}
		catch (final OperationException ex)
		{
			Registrations.finish(pSession, dataset, id, "Blocked", null, null, "The workflow could not start: " + ex.getMessage());
			throw new HubData.Refused(500, "The registration workflow could not start: " + ex.getMessage());
		}
		final String process = result.getProcessInstanceKey() == null ? null : result.getProcessInstanceKey().format();
		if (result.getProcessInstanceKey() != null)
		{
			Registrations.release(engine, result.getProcessInstanceKey(), user);
		}
		if (process != null)
		{
			Registrations.writeRegistration(pSession, dataset, id, pContext -> {
				final Adaptation r = Registrations.record(dataset, id);
				final ValueContextForUpdate v = pContext.getContext(r.getAdaptationName());
				v.setValue(process, Registrations.PROCESS);
				pContext.doModifyContent(r, v);
			});
		}
		final Map<String, Object> out = Registrations.describe(Registrations.record(dataset, id), pLocale);
		out.put("next", "Submitted".equals(out.get("status"))
			? "A reference data steward other than you approves or rejects it: in the EBX inbox, or with refdata_decide_registration / POST /v1/registrations/" + id + "/decision"
			: "Not registered: see outcome");
		return out;
	}

	static Date date(final String pText)
	{
		if (pText == null)
		{
			return null;
		}
		try
		{
			final SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
			f.setLenient(false);
			return f.parse(pText);
		}
		catch (final java.text.ParseException ex)
		{
			return null;
		}
	}

	/** Simulates the feed of a subscription without submitting anything: what the registration form's Simulate shows. */
	public static Map<String, Object> simulate(final Session pSession, final String pFeed)
	{
		final Map<String, Object> dry = Subscriptions.run(pSession, pFeed, true);
		dry.put("summary", Subscriptions.summary(dry));
		dry.put("canSubmit", Boolean.valueOf(Subscriptions.errors(dry) == 0 && !"FAILED".equals(String.valueOf(dry.get("status")))));
		return dry;
	}

	private static String newId(final Adaptation pDataset)
	{
		final String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
		for (int i = 0; i < 1000; i++)
		{
			final String id = "REG-" + stamp + "-" + String.format(Locale.ROOT, "%03d", Integer.valueOf(Math.floorMod(Registrations.SEQUENCE.incrementAndGet(), 1000)));
			if (Registrations.record(pDataset, id) == null)
			{
				return id;
			}
		}
		throw new HubData.Refused(503, "Too many registrations at once: retry");
	}

	interface Write
	{
		void run(com.orchestranetworks.service.ProcedureContext pContext) throws Exception;
	}

	/** Writes the registration table, as this module (it is read-only for everybody else, stewards included). */
	static void writeRegistration(final Session pSession, final Adaptation pDataset, final String pId, final Write pWrite)
	{
		final ProcedureResult done;
		Registrations.WRITING.set(Boolean.TRUE);
		try
		{
			done = ProgrammaticService.createForSession(pSession, pDataset.getHome()).execute(pContext -> {
				pContext.setAllPrivileges(true);
				// the module's own write: the registration trigger guards every other channel. Its ThreadLocal is not
				// enough on its own (a published model may load the trigger in another class loader), so triggers are off
				// for this procedure, which writes the registration table only
				pContext.setTriggerActivation(false);
				pWrite.run(pContext);
			});
		}
		finally
		{
			Registrations.WRITING.remove();
		}
		if (done.hasFailed())
		{
			throw new HubData.Refused(500, "Recording registration " + pId + " failed: " + done.getExceptionFullMessage(Locale.ENGLISH));
		}
	}

	/** Records the end of a registration: Registered, Rejected or Blocked, who decided, when and why. */
	static void finish(final Session pSession, final Adaptation pDataset, final String pId, final String pStatus, final String pDecidedBy,
		final String pNote, final String pOutcome)
	{
		final Adaptation r = Registrations.record(pDataset, pId);
		if (r == null)
		{
			return;
		}
		Registrations.writeRegistration(pSession, pDataset, pId, pContext -> {
			final ValueContextForUpdate v = pContext.getContext(r.getAdaptationName());
			v.setValue(pStatus, Registrations.REG_STATUS);
			if (pDecidedBy != null && !pDecidedBy.isEmpty())
			{
				v.setValue(pDecidedBy, Registrations.DECIDED_BY);
				v.setValue(new Date(), Registrations.DECIDED_AT);
			}
			if (pNote != null && !pNote.isEmpty())
			{
				v.setValue(Registrations.cut4000(pNote), Registrations.DECISION_NOTE);
			}
			if (pOutcome != null && !pOutcome.isEmpty())
			{
				v.setValue(Registrations.cut4000(pOutcome), Registrations.OUTCOME);
			}
			pContext.doModifyContent(r, v);
		});
	}

	// ------------------------------------------------------------------ read

	static Adaptation record(final Adaptation pDataset, final String pId)
	{
		if (pId == null || !pId.matches("REG-[0-9]{8}-[0-9]{6}-[0-9]{3}"))
		{
			return null;
		}
		final AdaptationTable t = pDataset.getTable(XwPaths.table(XwPaths.REGISTRATION));
		return t.lookupAdaptationByPrimaryKey(t.computePrimaryKey(new Object[] { pId }));
	}

	static Map<String, Object> describe(final Adaptation r, final Locale pLocale)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("id", r.getString(Path.parse("./id")));
		out.put("domainId", r.getString(Registrations.DOMAIN_ID));
		out.put("label", r.getString(XwPaths.LABEL));
		out.put("scope", r.getString(XwPaths.SCOPE));
		out.put("status", r.getString(Registrations.REG_STATUS));
		final List<String> fields = new ArrayList<String>(java.util.Arrays.asList(Registrations.TEXT_FIELDS));
		fields.remove("label");
		fields.addAll(java.util.Arrays.asList("reason", "requester", "channel", "decidedBy", "decisionNote", "processInstance", "outcome", "simulation"));
		for (final String f : fields)
		{
			if (r.getSchemaNode().getNode(Path.parse("./" + f)) == null)
			{
				continue;
			}
			final Object v = r.get(Path.parse("./" + f));
			if (v != null)
			{
				out.put(f, String.valueOf(v));
			}
		}
		out.put("sensitive", Boolean.valueOf(Boolean.TRUE.equals(r.get(XwPaths.SENSITIVE))));
		out.put("initialValues", Integer.valueOf(Registrations.values(r.getString(Registrations.INITIAL_VALUES)).size()));
		final SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT);
		if (r.getDate(Registrations.SUBMITTED_AT) != null)
		{
			out.put("submittedAt", iso.format(r.getDate(Registrations.SUBMITTED_AT)));
		}
		if (r.getDate(Registrations.DECIDED_AT) != null)
		{
			out.put("decidedAt", iso.format(r.getDate(Registrations.DECIDED_AT)));
		}
		return out;
	}

	/** Registrations, most recent first, optionally of one status; with what the caller may do on each. */
	public static Map<String, Object> list(final HubData pHub, final Repository pRepository, final String pStatus, final int pLimit, final Locale pLocale)
	{
		final Adaptation dataset = pHub.dataset();
		if (pStatus != null && !Arrays.asList("Submitted", "Registered", "Rejected", "Blocked").contains(pStatus))
		{
			throw new HubData.Refused(400, "status: Submitted, Registered, Rejected or Blocked");
		}
		final AdaptationTable t = dataset.getTable(XwPaths.table(XwPaths.REGISTRATION));
		final Request request = t.createRequest();
		request.setSession(pHub.session());
		if (pStatus != null)
		{
			request.setXPathFilter("./status='" + pStatus + "'");
		}
		final List<Adaptation> all = new ArrayList<Adaptation>();
		final RequestResult result = request.execute();
		try
		{
			for (Adaptation r = result.nextAdaptation(); r != null; r = result.nextAdaptation())
			{
				all.add(r);
			}
		}
		finally
		{
			result.close();
		}
		all.sort((a, b) -> b.getString(Path.parse("./id")).compareTo(a.getString(Path.parse("./id"))));
		final int limit = Math.max(1, Math.min(pLimit <= 0 ? 50 : pLimit, 200));
		final List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
		final String me = pHub.session().getUserReference().getUserId();
		final boolean steward = Governance.isSteward(pHub.session());
		for (final Adaptation r : all.subList(0, Math.min(limit, all.size())))
		{
			final Map<String, Object> d = Registrations.describe(r, pLocale);
			final boolean open = "Submitted".equals(d.get("status"));
			d.put("youMayDecide", Boolean.valueOf(open && steward && !FourEyesUserTask.selfApproval(String.valueOf(d.get("requester")), me)));
			d.put("youMayWithdraw", Boolean.valueOf(open && me.equals(d.get("requester"))));
			rows.add(d);
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("total", Integer.valueOf(all.size()));
		out.put("registrations", rows);
		out.put("scopes", Registrations.scopes());
		return out;
	}

	public static Map<String, Object> get(final HubData pHub, final String pId, final Locale pLocale)
	{
		final Adaptation r = Registrations.record(pHub.dataset(), pId);
		if (r == null)
		{
			throw new HubData.Refused(404, "No registration " + pId);
		}
		return Registrations.describe(r, pLocale);
	}

	/** What each scope means, for forms and agents. */
	public static Map<String, Object> scopes()
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("Global", "The list as an external authority publishes it (ISO, GS1, a regulator). Values come only from the publisher, through a hub table; nobody types them in. Needs publisher, and hubTable + hubCodeField when the hub loads it.");
		out.put("Hybrid", "A global list plus your organisation's own values (origin Local), e.g. ISO 3166 plus internal territories. Needs hubTable + hubCodeField, or a Subscription feed that loads the provider\u2019s values; initialValues are your additions.");
		out.put("Local", "Your organisation's own list, maintained by its stewards (e.g. customer segments, internal cost categories). No hub table; initialValues are the list.");
		return out;
	}

	// ------------------------------------------------------------------ decide

	/**
	 * A steward's decision on a submitted registration, with the steward's own session, exactly as in the inbox: the work
	 * item must be offered to them, the requester cannot approve their own request (they may reject it to withdraw it), and
	 * a rejection needs a reason.
	 *
	 * @param pDecision approve or reject
	 */
	public static Map<String, Object> decide(final Session pSession, final Repository pRepository, final HubData pHub, final String pId,
		final String pDecision, final String pNote, final Locale pLocale)
	{
		final Adaptation dataset = pHub.dataset();
		final Adaptation r = Registrations.record(dataset, pId);
		if (r == null)
		{
			throw new HubData.Refused(404, "No registration " + pId);
		}
		if (!"approve".equals(pDecision) && !"reject".equals(pDecision))
		{
			throw new HubData.Refused(400, "decision: approve or reject");
		}
		if (!"Submitted".equals(r.getString(Registrations.REG_STATUS)))
		{
			throw new HubData.Refused(409, pId + " is " + r.getString(Registrations.REG_STATUS) + ": there is nothing to decide");
		}
		final String note = Registrations.trim(pNote);
		if ("reject".equals(pDecision) && note == null)
		{
			throw new HubData.Refused(400, "A rejection needs a reason (note): the requester reads it");
		}
		if (note != null && note.length() > 2000)
		{
			throw new HubData.Refused(400, "note: 2,000 characters at most");
		}
		final String user = pSession.getUserReference().getUserId();
		final String requester = r.getString(Registrations.REQUESTER);
		if ("approve".equals(pDecision) && FourEyesUserTask.selfApproval(requester, user))
		{
			throw new HubData.Refused(403, "You asked for this registration, so another reference data steward must approve it (four eyes). You may reject it to withdraw it.");
		}
		final boolean withdraw = "reject".equals(pDecision) && user.equals(requester);
		if (!withdraw && !Governance.isSteward(pSession))
		{
			throw new HubData.Refused(403, "Only a reference data steward (role " + Governance.stewardRole() + ") or an administrator decides registrations");
		}
		final String process = r.getString(Registrations.PROCESS);
		if (process == null)
		{
			throw new HubData.Refused(409, pId + " has no workflow: it cannot be decided (ask an administrator)");
		}
		final WorkflowEngine engine = WorkflowEngine.getFromRepository(pRepository, pSession);
		final ProcessInstanceKey key;
		try
		{
			key = ProcessInstanceKey.parse(process);
		}
		catch (final RuntimeException ex)
		{
			throw new HubData.Refused(409, pId + ": workflow " + process + " not found");
		}
		// the approval step of this registration, whoever holds it: a synchronous launch starts it for the requester when the
		// requester may take it (a steward), so a steward who decides takes it over
		UserTask.WorkItem item = null;
		final com.orchestranetworks.workflow.ProcessInstance instance = engine.getProcessInstance(key);
		for (final UserTask.WorkItem w : instance == null ? java.util.Collections.<UserTask.WorkItem> emptyList() : instance.getWorkItems())
		{
			if (w.getState() != null && !w.getState().isCompleted() && !w.getState().isError())
			{
				item = w;
				break;
			}
		}
		if (item != null && item.getUserReference() != null && !user.equals(item.getUserReference().getUserId()))
		{
			try
			{
				engine.deallocateWorkItem(item.getWorkItemKey());
			}
			catch (final RuntimeException ex)
			{
				throw new HubData.Refused(409, "The approval of " + pId + " is held by " + item.getUserReference().getUserId() + ": they release it, or an administrator does");
			}
		}
		if (item == null)
		{
			if (withdraw)
			{
				throw new HubData.Refused(409, "The approval step of " + pId + " is not offered to you: ask a steward to reject it");
			}
			throw new HubData.Refused(409, "No open approval of " + pId + " is offered to you (already taken by another steward, or still being prepared)");
		}
		try
		{
			try
			{
				engine.allocateWorkItemToMyself(item.getWorkItemKey());
			}
			catch (final OperationException | RuntimeException ex)
			{
				// already allocated to the caller
			}
			final SessionInteraction interaction = engine.createOrOpenInteraction(item.getWorkItemKey());
			if (note != null)
			{
				interaction.setComment(note);
			}
			final SessionInteraction.DecisionResult done = "approve".equals(pDecision) ? interaction.accept() : interaction.reject();
			if (done.hasFailed())
			{
				final StringBuilder why = new StringBuilder();
				for (final UserMessage m : done.getErrorMessages())
				{
					why.append(why.length() == 0 ? "" : "; ").append(m.formatMessage(pLocale));
				}
				if (why.length() == 0 && done.getException() != null)
				{
					why.append(done.getException().getMessage());
				}
				throw new HubData.Refused(409, "Not decided: " + why);
			}
		}
		catch (final OperationException | com.orchestranetworks.interactions.InteractionException ex)
		{
			throw new HubData.Refused(409, "Not decided: " + ex.getMessage());
		}
		final Map<String, Object> out = Registrations.describe(Registrations.record(dataset, pId), pLocale);
		out.put("decision", pDecision);
		out.put("decidedBy", user);
		if ("Submitted".equals(out.get("status")))
		{
			out.put("next", "Decision recorded; the workflow is finishing the registration (read it again in a moment)");
		}
		return out;
	}

	/** A synchronous launch starts the next user task for the launcher when the launcher may take it: give the approval back to the stewards. */
	static void release(final WorkflowEngine pEngine, final ProcessInstanceKey pKey, final String pRequester)
	{
		try
		{
			final com.orchestranetworks.workflow.ProcessInstance instance = pEngine.getProcessInstance(pKey);
			for (final UserTask.WorkItem w : instance == null ? java.util.Collections.<UserTask.WorkItem> emptyList() : instance.getWorkItems())
			{
				if (w.getUserReference() != null && pRequester.equals(w.getUserReference().getUserId()) && w.getState() != null && !w.getState().isCompleted())
				{
					pEngine.deallocateWorkItem(w.getWorkItemKey());
				}
			}
		}
		catch (final RuntimeException ex)
		{
			// left with the requester: an administrator reallocates it from the inbox; a decision by another steward takes it over
		}
	}

	// ------------------------------------------------------------------ helpers

	static String trim(final String pValue)
	{
		return pValue == null || pValue.trim().isEmpty() ? null : pValue.trim();
	}

	private static String nz(final String pValue)
	{
		return pValue == null ? "" : pValue.replace('|', '/');
	}

	private static String cut(final String pValue)
	{
		return pValue.length() > 40 ? pValue.substring(0, 40) + "…" : pValue;
	}

	static String cut4000(final String pValue)
	{
		return pValue.length() > 4000 ? pValue.substring(0, 3999) + "…" : pValue;
	}
}
