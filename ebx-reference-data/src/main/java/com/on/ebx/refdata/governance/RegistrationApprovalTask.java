package com.on.ebx.refdata.governance;

import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.workflow.UserTask;
import com.orchestranetworks.workflow.UserTaskBeforeWorkItemCompletionContext;
import com.orchestranetworks.workflow.UserTaskWorkItemCompletionContext;

/**
 * <i>Approve the registration</i>: four eyes (the requester cannot approve their own registration, administrators
 * included; rejecting it withdraws it), a reason for any rejection, and the decision recorded in the data context
 * ({@code decidedBy}, {@code decisionNote}) for the registration's audit trail, whether it was taken in the inbox, the
 * hub page, the REST API or by an agent through MCP.
 */
public final class RegistrationApprovalTask extends UserTask
{
	@Override
	public void checkBeforeWorkItemCompletion(final UserTaskBeforeWorkItemCompletionContext pContext)
	{
		final Session session = pContext.getSession();
		final String user = session == null || session.getUserReference() == null ? null : session.getUserReference().getUserId();
		if (pContext.isAcceptAction() && FourEyesUserTask.selfApproval(pContext.getVariableString("requester"), user))
		{
			pContext.reportMessage(UserMessage.createError(
				"You asked for this registration, so another reference data steward must approve it (four eyes). You can reject it to withdraw it."));
		}
	}

	@Override
	public void handleWorkItemCompletion(final UserTaskWorkItemCompletionContext pContext) throws OperationException
	{
		final UserTask.WorkItem item = pContext.getCompletedWorkItem();
		if (item != null)
		{
			pContext.setVariableString("decidedBy", item.getUserReference() == null ? "" : item.getUserReference().getUserId());
			pContext.setVariableString("decisionNote", item.getComment() == null ? "" : item.getComment());
		}
		super.handleWorkItemCompletion(pContext);
	}
}
