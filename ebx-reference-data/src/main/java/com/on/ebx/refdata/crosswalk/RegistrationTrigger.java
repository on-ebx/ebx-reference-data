package com.on.ebx.refdata.crosswalk;

import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.schema.trigger.BeforeCreateOccurrenceContext;
import com.orchestranetworks.schema.trigger.BeforeDeleteOccurrenceContext;
import com.orchestranetworks.schema.trigger.BeforeModifyOccurrenceContext;
import com.orchestranetworks.schema.trigger.TableTrigger;
import com.orchestranetworks.schema.trigger.TriggerSetupContext;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Profile;

/**
 * The registration table is the audit trail of the registrations: only this module writes it ({@link Registrations},
 * the workflow {@value Registrations#WORKFLOW}), whatever the channel; forms, imports, Data Services and scripts are
 * refused, stewards included. An administrator may delete a registration that is no longer waiting (test data).
 */
public class RegistrationTrigger extends TableTrigger
{
	static final String REFUSED = "Registrations are recorded by the registration workflow only: use Register reference data in the hub page, "
		+ "POST /ebx-reference-data/rest/v1/registrations or the MCP tool refdata_register_domain.";

	/** Accepted for symmetry with the hub's other triggers; the registration table is always guarded. */
	public void setEnabled(final boolean pEnabled)
	{
		// always on
	}

	@Override
	public void setup(final TriggerSetupContext pContext)
	{
		// nothing to set up
	}

	@Override
	public void handleBeforeCreate(final BeforeCreateOccurrenceContext pContext) throws OperationException
	{
		if (!Registrations.writing())
		{
			throw OperationException.createError(UserMessage.createError(RegistrationTrigger.REFUSED));
		}
	}

	@Override
	public void handleBeforeModify(final BeforeModifyOccurrenceContext pContext) throws OperationException
	{
		if (!Registrations.writing())
		{
			throw OperationException.createError(UserMessage.createError(RegistrationTrigger.REFUSED));
		}
	}

	@Override
	public void handleBeforeDelete(final BeforeDeleteOccurrenceContext pContext) throws OperationException
	{
		if (Registrations.writing())
		{
			return;
		}
		final boolean admin = pContext.getSession() != null && pContext.getSession().isUserInRole(Profile.ADMINISTRATOR);
		if (!admin || "Submitted".equals(pContext.getAdaptationOccurrence().getString(Registrations.REG_STATUS)))
		{
			throw OperationException.createError(UserMessage.createError(admin
				? "This registration is waiting for a steward: reject it first (it stays in the audit trail as Rejected)."
				: RegistrationTrigger.REFUSED));
		}
	}
}
