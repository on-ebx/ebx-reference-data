package com.on.ebx.refdata.governance;

import com.on.ebx.refdata.OfflineTests;

/** Offline tests of the governance layer's pure parts. */
public final class GovernanceTestAccess
{
	public static void run()
	{
		OfflineTests.ok("governance enforced by default", Governance.enforced());
		OfflineTests.ok("master is ReferenceData by default", Governance.masterDataspaces().contains("ReferenceData"));
		OfflineTests.eq("steward role default", "ReferenceDataSteward", Governance.stewardRole());
		OfflineTests.ok("no session = system procedure", Governance.isSteward(null));
		OfflineTests.ok("not locked outside a master", !Governance.locked(null, null));
		OfflineTests.eq("verb create", "New", ChangeRequests.verb("create"));
		OfflineTests.eq("verb edit", "Change", ChangeRequests.verb("edit"));
		OfflineTests.eq("verb retire", "Retire", ChangeRequests.verb("retire"));
		OfflineTests.eq("verb delete", "Delete", ChangeRequests.verb("delete"));
		OfflineTests.eq("actions", 5, ChangeRequests.ACTIONS.length);
		OfflineTests.eq("verb review", "Review", ChangeRequests.verb("review"));
		final ChangeRequestPrepareBean bean = new ChangeRequestPrepareBean();
		OfflineTests.eq("predicate of a record xpath", "./code='AN'", bean.predicateOf("/root/Continent[./code='AN']"));
		OfflineTests.eq("predicate of a bare predicate", "./code='AN'", bean.predicateOf("./code='AN'"));
		OfflineTests.eq("lifecycle status path", "./lifecycle/status", ChangeRequestPrepareBean.LIFECYCLE_STATUS.format());
		final ReferenceGuardTrigger trigger = new ReferenceGuardTrigger();
		OfflineTests.ok("trigger enabled by default", trigger.isEnabled());
		trigger.setEnabled(false);
		OfflineTests.ok("trigger can be disabled per table", !trigger.isEnabled());
		OfflineTests.ok("delete guard on by default", ReferenceGuardTrigger.enabled());
		OfflineTests.ok("four eyes: requester cannot approve", FourEyesUserTask.selfApproval("admin", "admin"));
		OfflineTests.ok("four eyes: another user can", !FourEyesUserTask.selfApproval("kmiller", "admin"));
		OfflineTests.ok("four eyes: unknown requester does not block", !FourEyesUserTask.selfApproval(null, "admin"));
		OfflineTests.eq("expiry predicate", "date-less-than(./lifecycle/validTo, '2026-12-04') and (osd:is-null(./lifecycle/status) or ./lifecycle/status != 'Retired')",
			Expiry.predicate("2026-12-04"));
		OfflineTests.ok("expiry day format", Expiry.today().matches("\\d{4}-\\d{2}-\\d{2}"));
		OfflineTests.eq("plain date", "2026-01-31", Expiry.plain(new java.util.GregorianCalendar(2026, 0, 31).getTime()));
	}
}
