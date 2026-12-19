package com.on.ebx.refdata.crosswalk;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.on.ebx.refdata.core.HubData;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.BranchKey;
import com.orchestranetworks.instance.HomeCreationSpec;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.ValueContextForUpdate;
import com.orchestranetworks.workflow.ScriptTaskBean;
import com.orchestranetworks.workflow.ScriptTaskBeanContext;

/**
 * First step of a registration: checks the proposal again (the master may have changed since it was submitted), then
 * builds the new domain in a dataspace of its own, {@code RefDataReg-<process>}: the domain record, the requester's
 * initial values (origin Local) and, for a Global or Hybrid domain backed by a hub table, its global values synchronised
 * from that table (origin Global). The steward compares that dataspace with the master before approving.
 * Outputs: childDataspace, blocked ("true"/"false"), outcome.
 */
public final class RegistrationPrepareBean extends ScriptTaskBean
{
	private String registrationId;
	private String dataspace;
	private String dataset;
	private String requester;
	private String childDataspace;
	private String blocked;
	private String outcome;

	@Override
	public void executeScript(final ScriptTaskBeanContext pContext) throws OperationException
	{
		this.blocked = "true";
		this.childDataspace = "";
		final Repository repository = pContext.getRepository();
		final AdaptationHome master = repository.lookupHome(HomeKey.forBranchName(this.dataspace));
		final Adaptation hub = master == null ? null : master.findAdaptationOrNull(AdaptationName.forName(this.dataset));
		final Adaptation reg = hub == null ? null : Registrations.record(hub, this.registrationId);
		if (reg == null)
		{
			this.outcome = "No registration " + this.registrationId + " in " + this.dataspace + "/" + this.dataset;
			return;
		}
		final Map<String, String> p = RegistrationPrepareBean.proposalOf(reg);
		final List<String> problems = Registrations.problems(hub, p, this.registrationId);
		if (!problems.isEmpty())
		{
			this.outcome = "Not registered: " + String.join("; ", problems);
			return;
		}
		final String name = "RefDataReg-" + pContext.getProcessInstanceKey().getId();
		final HomeCreationSpec spec = new HomeCreationSpec();
		spec.setParent(master);
		spec.setKey(HomeKey.forBranchName(name));
		spec.setHomeToCopyPermissionsFrom(master);
		if (this.requester != null && !this.requester.isEmpty())
		{
			spec.setOwner(Profile.forUser(this.requester));
		}
		spec.setLabel(UserMessage.createInfo("Registration " + this.registrationId + ": " + p.get("scope") + " " + p.get("domainId")));
		final AdaptationHome child = repository.createHome(spec, pContext.getSession());
		pContext.registerDataSpaceToCloseOnProcessInstanceTermination(BranchKey.forBranchName(name));
		this.childDataspace = name;
		final Adaptation ds = child.findAdaptationOrNull(AdaptationName.forName(this.dataset));
		final List<String[]> values = Registrations.values(p.get("initialValues"), p.get("codePattern"));
		final String language = p.get("languages") == null ? "en" : p.get("languages").replace(" ", "").split(",")[0];
		final ProcedureResult done = ProgrammaticService.createForSession(pContext.getSession(), child).execute(pProcedure -> {
			pProcedure.setAllPrivileges(true);
			final AdaptationTable domains = ds.getTable(XwPaths.table(XwPaths.DOMAIN));
			final ValueContextForUpdate d = pProcedure.getContextForNewOccurrence(domains);
			d.setValue(p.get("domainId"), XwPaths.ID);
			d.setValue("Reference", XwPaths.KIND);
			d.setValue(p.get("scope"), XwPaths.SCOPE);
			for (final String f : Registrations.TEXT_FIELDS)
			{
				if (p.get(f) != null)
				{
					d.setValue(p.get(f), Path.parse("./" + f));
				}
			}
			d.setValue(Boolean.valueOf(p.get("sensitive")), XwPaths.SENSITIVE);
			d.setValue(Registrations.date(p.get("licenceRenewal")), XwPaths.RENEWAL);
			if (p.get("source") == null)
			{
				d.setValue(p.get("hubTable") == null ? "Typed" : "Hub", XwPaths.SOURCE);
			}
			d.setValue(this.registrationId, XwPaths.REGISTRATION_FIELD);
			if (p.get("codePattern") != null && CodePattern.valid(p.get("codePattern")))
			{
				int generated = 0;
				for (final String[] v : values)
				{
					for (long n = 1; n <= values.size(); n++)
					{
						if (CodePattern.format(p.get("codePattern"), n).equals(v[0]))
						{
							generated = (int) Math.max(generated, n);
						}
					}
				}
				d.setValue(Integer.valueOf(generated + 1), XwPaths.CODE_NEXT);
			}
			d.setValue("Registered by " + this.registrationId + (p.get("reason") == null ? "" : ": " + Registrations.cut4000(p.get("reason"))),
				Path.parse("./lifecycle/changeNote"));
			pProcedure.doCreateOccurrence(d, domains);
			final AdaptationTable table = ds.getTable(XwPaths.table(XwPaths.REFERENCE_VALUE));
			int order = 0;
			for (final String[] v : values)
			{
				final ValueContextForUpdate c = pProcedure.getContextForNewOccurrence(table);
				c.setValue(p.get("domainId"), XwPaths.DOMAIN_FIELD);
				c.setValue(v[0], XwPaths.CODE);
				c.setValue(v[1], XwPaths.LABEL);
				c.setValue(language, XwPaths.LANGUAGE);
				c.setValue(v[2].isEmpty() ? null : v[2].replace(',', '|'), XwPaths.SYNONYMS);
				c.setValue("Local", XwPaths.ORIGIN);
				c.setValue(Integer.valueOf(++order), XwPaths.ORDER);
				pProcedure.doCreateOccurrence(c, table);
			}
		});
		if (done.hasFailed())
		{
			this.outcome = "Not registered: " + done.getExceptionFullMessage(Locale.ENGLISH);
			return;
		}
		String global = "";
		if (p.get("hubTable") != null && !"Subscription".equals(p.get("source")))
		{
			try
			{
				final Map<String, Object> sync = new Crosswalk(HubData.open(repository, pContext.getSession(), name, this.dataset, Locale.ENGLISH), Locale.ENGLISH)
					.privileged().syncHub(p.get("domainId"));
				global = sync.get("created") + ("Local".equals(p.get("scope")) ? " values linked from " + (p.get("sourceDataset") == null ? "" : p.get("sourceDataset") + " ") : " global values from ") + p.get("hubTable") + ", ";
			}
			catch (final RuntimeException ex)
			{
				this.outcome = "Not registered: the global values of " + p.get("hubTable") + " could not be read (" + ex.getMessage() + ")";
				return;
			}
		}
		this.blocked = "false";
		this.outcome = p.get("scope") + " domain " + p.get("domainId") + " with " + global + values.size() + " local value" + (values.size() == 1 ? "" : "s");
	}

	static Map<String, String> proposalOf(final Adaptation pRegistration)
	{
		final Map<String, String> p = new java.util.LinkedHashMap<String, String>();
		p.put("domainId", pRegistration.getString(Registrations.DOMAIN_ID));
		p.put("scope", pRegistration.getString(XwPaths.SCOPE));
		for (final String f : Registrations.TEXT_FIELDS)
		{
			p.put(f, Registrations.trim(pRegistration.getString(Path.parse("./" + f))));
		}
		p.put("sensitive", String.valueOf(Boolean.TRUE.equals(pRegistration.get(XwPaths.SENSITIVE))));
		final Object renewal = pRegistration.get(XwPaths.RENEWAL);
		p.put("licenceRenewal", renewal instanceof java.util.Date ? new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format((java.util.Date) renewal) : null);
		p.put("initialValues", pRegistration.getString(Registrations.INITIAL_VALUES));
		p.put("reason", pRegistration.getString(Registrations.REASON));
		return p;
	}

	public void setRegistrationId(final String pRegistrationId) { this.registrationId = pRegistrationId; }
	public void setDataspace(final String pDataspace) { this.dataspace = pDataspace; }
	public void setDataset(final String pDataset) { this.dataset = pDataset; }
	public void setRequester(final String pRequester) { this.requester = pRequester; }
	public String getChildDataspace() { return this.childDataspace; }
	public String getBlocked() { return this.blocked; }
	public String getOutcome() { return this.outcome; }
}
