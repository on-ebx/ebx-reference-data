package com.on.ebx.refdata.governance;

import java.util.Locale;

import com.onwbp.adaptation.AdaptationHome;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.workflow.ScriptTaskBean;
import com.orchestranetworks.workflow.ScriptTaskBeanContext;

/**
 * Last step of a change request. {@code mode=merge}: merges the child dataspace into the master (the steward approved
 * it), then closes it. {@code mode=close}: closes it without merging (cancelled, rejected, nothing changed or blocked).
 * Output: outcome.
 */
public final class ChangeRequestFinishBean extends ScriptTaskBean
{
	private String mode;
	private String childDataspace;
	private String outcome;

	@Override
	public void executeScript(final ScriptTaskBeanContext pContext) throws OperationException
	{
		final Repository repository = pContext.getRepository();
		final AdaptationHome child = this.childDataspace == null || this.childDataspace.isEmpty() ? null
			: repository.lookupHome(HomeKey.forBranchName(this.childDataspace));
		if (child == null || !child.isOpen())
		{
			this.outcome = "closed";
			return;
		}
		if ("merge".equals(this.mode))
		{
			final AdaptationHome parent = child.getParentBranch();
			final ProcedureResult done;
			Governance.MERGING.set(Boolean.TRUE);
			try
			{
				done = ProgrammaticService.createForSession(pContext.getSession(), parent).execute(pProcedure -> {
					pProcedure.setAllPrivileges(true);
					pProcedure.doMergeToParent(child);
				});
			}
			finally
			{
				Governance.MERGING.remove();
			}
			if (done.hasFailed())
			{
				// left open for an administrator: the process stops in error with the reason
				throw OperationException.createError("Merging " + this.childDataspace + " failed: " + done.getExceptionFullMessage(Locale.ENGLISH));
			}
			this.outcome = "merged";
			return;
		}
		repository.closeHome(child, pContext.getSession());
		this.outcome = "closed";
	}

	public void setMode(final String pMode) { this.mode = pMode; }
	public void setChildDataspace(final String pChildDataspace) { this.childDataspace = pChildDataspace; }
	public String getOutcome() { return this.outcome; }
}
