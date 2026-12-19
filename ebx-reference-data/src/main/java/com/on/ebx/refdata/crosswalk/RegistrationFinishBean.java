package com.on.ebx.refdata.crosswalk;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.workflow.ScriptTaskBean;
import com.orchestranetworks.workflow.ScriptTaskBeanContext;

/**
 * Last step of a registration: records its end in the registration table (status Registered, Rejected or Blocked, who
 * decided, when, the decision note and the outcome). On Registered, also links the new domain to the business glossary
 * of the Data Catalog when it is installed ({@link CatalogLinks}).
 */
public final class RegistrationFinishBean extends ScriptTaskBean
{
	private String registrationId;
	private String dataspace;
	private String dataset;
	private String status;
	private String decidedBy;
	private String decisionNote;
	private String outcome;

	@Override
	public void executeScript(final ScriptTaskBeanContext pContext) throws OperationException
	{
		final AdaptationHome master = pContext.getRepository().lookupHome(HomeKey.forBranchName(this.dataspace));
		final Adaptation hub = master == null ? null : master.findAdaptationOrNull(AdaptationName.forName(this.dataset));
		if (hub == null)
		{
			return;
		}
		String result = this.outcome == null ? "" : this.outcome;
		if ("Rejected".equals(this.status) && !result.isEmpty())
		{
			result = "Not created (the workflow had prepared: " + result + ")";
		}
		if ("Registered".equals(this.status))
		{
			final Adaptation reg = Registrations.record(hub, this.registrationId);
			final String domain = reg == null ? null : reg.getString(Registrations.DOMAIN_ID);
			if (domain != null)
			{
				final String activated = Subscriptions.activate(pContext.getRepository(), pContext.getSession(), hub, domain);
				if (activated != null)
				{
					result = result + (result.isEmpty() ? "" : " · ") + activated;
				}
				final String link = CatalogLinks.linkDomain(pContext.getRepository(), pContext.getSession(), hub, domain);
				if (link != null)
				{
					result = result + (result.isEmpty() ? "" : " · ") + link;
				}
			}
		}
		Registrations.finish(pContext.getSession(), hub, this.registrationId, this.status, this.decidedBy, this.decisionNote, result);
	}

	public void setRegistrationId(final String pRegistrationId) { this.registrationId = pRegistrationId; }
	public void setDataspace(final String pDataspace) { this.dataspace = pDataspace; }
	public void setDataset(final String pDataset) { this.dataset = pDataset; }
	public void setStatus(final String pStatus) { this.status = pStatus; }
	public void setDecidedBy(final String pDecidedBy) { this.decidedBy = pDecidedBy; }
	public void setDecisionNote(final String pDecisionNote) { this.decisionNote = pDecisionNote; }
	public void setOutcome(final String pOutcome) { this.outcome = pOutcome; }
}
