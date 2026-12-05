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
		OfflineTests.eq("actions", 4, ChangeRequests.ACTIONS.length);
		final ChangeRequestPrepareBean bean = new ChangeRequestPrepareBean();
		OfflineTests.eq("predicate of a record xpath", "./code='AN'", bean.predicateOf("/root/Continent[./code='AN']"));
		OfflineTests.eq("predicate of a bare predicate", "./code='AN'", bean.predicateOf("./code='AN'"));
		OfflineTests.eq("lifecycle status path", "./lifecycle/status", ChangeRequestPrepareBean.LIFECYCLE_STATUS.format());
		final ReferenceGuardTrigger trigger = new ReferenceGuardTrigger();
		OfflineTests.ok("trigger enabled by default", trigger.isEnabled());
		trigger.setEnabled(false);
		OfflineTests.ok("trigger can be disabled per table", !trigger.isEnabled());
		OfflineTests.ok("delete guard on by default", ReferenceGuardTrigger.enabled());
	}
}
