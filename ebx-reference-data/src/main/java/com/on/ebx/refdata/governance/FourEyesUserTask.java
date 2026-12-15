package com.on.ebx.refdata.governance;

import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.workflow.UserTask;
import com.orchestranetworks.workflow.UserTaskBeforeWorkItemCompletionContext;

/**
 * Four eyes on the approval of a change request: whoever asked for the change cannot approve it, administrators included.
 * Rejecting your own request is allowed (it withdraws it). {@code -Debx.refdata.fourEyes=false} lets a requester approve
 * (a single-person evaluation server).
 */
public final class FourEyesUserTask extends UserTask
{
	public static boolean enforced()
	{
		return !"false".equalsIgnoreCase(System.getProperty("ebx.refdata.fourEyes", "true").trim());
	}

	/** True when this user may not approve the request of that requester. */
	public static boolean selfApproval(final String pRequester, final String pUser)
	{
		return FourEyesUserTask.enforced() && pRequester != null && !pRequester.isEmpty() && pRequester.equals(pUser);
	}

	@Override
	public void checkBeforeWorkItemCompletion(final UserTaskBeforeWorkItemCompletionContext pContext)
	{
		if (!pContext.isAcceptAction())
		{
			return;
		}
		final Session session = pContext.getSession();
		final String user = session == null || session.getUserReference() == null ? null : session.getUserReference().getUserId();
		if (FourEyesUserTask.selfApproval(pContext.getVariableString("requester"), user))
		{
			pContext.reportMessage(UserMessage.createError(
				"You asked for this change, so another reference data steward must approve it (four eyes). You can reject it to withdraw it."));
		}
	}
}
