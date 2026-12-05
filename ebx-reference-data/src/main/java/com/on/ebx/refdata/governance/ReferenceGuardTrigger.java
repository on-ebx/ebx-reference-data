package com.on.ebx.refdata.governance;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.schema.trigger.BeforeDeleteOccurrenceContext;
import com.orchestranetworks.schema.trigger.TableTrigger;
import com.orchestranetworks.schema.trigger.TriggerSetupContext;
import com.orchestranetworks.service.OperationException;

/**
 * The governance trigger of every table of the hub.
 * <p>
 * <b>Master lock.</b> In a master dataspace (see {@link Governance}), only an administrator or a reference data steward
 * creates, changes or deletes records directly; anybody else is refused with a pointer to the change request. This holds
 * for every channel (forms, imports, Data Services, scripts); the change request's own merge is let through.
 * <p>
 * <b>Delete guard.</b> Refuses to delete a reference record that another record still uses (in the hub or in any dataset whose model points at
 * the hub), whoever deletes it and however: form, table view, import, REST, workflow. The message says where it is used,
 * so the user can change or remove those references first. Declared on every table of the hub's model.
 * <p>
 * Switched off with {@code -Debx.refdata.deleteGuard=false} (bulk clean-ups by an administrator).
 */
public final class ReferenceGuardTrigger extends TableTrigger
{
	/** {@code <enabled>false</enabled>} in the data model switches the trigger off for one table. */
	private boolean enabled = true;

	public void setEnabled(final boolean pEnabled)
	{
		this.enabled = pEnabled;
	}

	public boolean isEnabled()
	{
		return this.enabled;
	}

	@Override
	public void setup(final TriggerSetupContext pContext)
	{
		// no parameter
	}

	static boolean enabled()
	{
		return !"false".equalsIgnoreCase(System.getProperty("ebx.refdata.deleteGuard", "true").trim());
	}

	static void lock(final com.onwbp.adaptation.AdaptationHome pHome, final com.orchestranetworks.service.Session pSession) throws OperationException
	{
		if (Governance.locked(pHome, pSession))
		{
			throw OperationException.createError(UserMessage.createError(
				"Reference data in " + pHome.getKey().getName() + " changes through a change request approved by a reference data steward: use Request a new record, Request a change, Request retirement or Request deletion."));
		}
	}

	@Override
	public void handleBeforeCreate(final com.orchestranetworks.schema.trigger.BeforeCreateOccurrenceContext pContext) throws OperationException
	{
		if (!this.enabled)
		{
			return;
		}
		ReferenceGuardTrigger.lock(pContext.getAdaptationHome(), pContext.getSession());
	}

	@Override
	public void handleBeforeModify(final com.orchestranetworks.schema.trigger.BeforeModifyOccurrenceContext pContext) throws OperationException
	{
		if (!this.enabled)
		{
			return;
		}
		ReferenceGuardTrigger.lock(pContext.getAdaptationHome(), pContext.getSession());
	}

	@Override
	public void handleBeforeDelete(final BeforeDeleteOccurrenceContext pContext) throws OperationException
	{
		if (!this.enabled)
		{
			return;
		}
		ReferenceGuardTrigger.lock(pContext.getAdaptationHome(), pContext.getSession());
		if (!ReferenceGuardTrigger.enabled())
		{
			return;
		}
		final Adaptation record = pContext.getAdaptationOccurrence();
		if (WhereUsed.count(record) > 0)
		{
			final String what = record.getContainerTable().getTableNode().getLabel(java.util.Locale.ENGLISH) + " " + record.getOccurrencePrimaryKey().format();
			throw OperationException.createError(UserMessage.createError("Cannot delete " + what + ": it is "
				+ WhereUsed.summary(record, 4) + ". Change or remove those references first (Where used shows them), or retire the record instead."));
		}
	}
}
