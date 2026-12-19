package com.on.ebx.refdata.core;

import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.schema.trigger.BeforeCreateOccurrenceContext;
import com.orchestranetworks.schema.trigger.BeforeDeleteOccurrenceContext;
import com.orchestranetworks.schema.trigger.BeforeModifyOccurrenceContext;
import com.orchestranetworks.schema.trigger.TableTrigger;
import com.orchestranetworks.schema.trigger.TriggerSetupContext;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Profile;

/**
 * The usage tables are a record of what happened: only this module writes them ({@link Usage}, with triggers off);
 * forms, imports, Data Services and scripts are refused. An administrator may delete rows (test data, privacy request).
 */
public class UsageTrigger extends TableTrigger
{
	static final String REFUSED = "Usage statistics are recorded by the Reference Data Hub module only.";

	@Override
	public void setup(final TriggerSetupContext pContext)
	{
		// nothing to set up
	}

	@Override
	public void handleBeforeCreate(final BeforeCreateOccurrenceContext pContext) throws OperationException
	{
		throw OperationException.createError(UserMessage.createError(UsageTrigger.REFUSED));
	}

	@Override
	public void handleBeforeModify(final BeforeModifyOccurrenceContext pContext) throws OperationException
	{
		throw OperationException.createError(UserMessage.createError(UsageTrigger.REFUSED));
	}

	@Override
	public void handleBeforeDelete(final BeforeDeleteOccurrenceContext pContext) throws OperationException
	{
		if (pContext.getSession() == null || !pContext.getSession().isUserInRole(Profile.ADMINISTRATOR))
		{
			throw OperationException.createError(UserMessage.createError(UsageTrigger.REFUSED));
		}
	}
}
