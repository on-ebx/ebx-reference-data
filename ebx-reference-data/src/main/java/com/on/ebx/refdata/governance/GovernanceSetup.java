package com.on.ebx.refdata.governance;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import com.on.ebx.refdata.core.HubData;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.service.ValueContextForUpdate;
import com.orchestranetworks.workflow.PublishedProcessKey;
import com.orchestranetworks.workflow.WorkflowEngine;

/**
 * State and installation of the governance layer: the steward role in EBX's built-in directory, the change request workflow
 * publication, the settings. Creating roles needs an administrator and the built-in directory (dataspace and dataset
 * {@code ebx-directory}, table {@code /directory/roles}); with an external directory (LDAP, SSO) the roles are created
 * there instead and this reports them as unknown.
 */
public final class GovernanceSetup
{
	static final String DIRECTORY = "ebx-directory";
	static final Path ROLES = Path.parse("/directory/roles");

	private GovernanceSetup()
	{
	}

	public static Map<String, Object> status(final Repository pRepository, final Session pSession)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("mode", Governance.enforced() ? "enforced" : "open");
		out.put("masterDataspaces", Governance.masterDataspaces());
		out.put("deleteGuard", Boolean.valueOf(ReferenceGuardTrigger.enabled()));
		final Map<String, Object> roles = new LinkedHashMap<String, Object>();
		roles.put("steward", GovernanceSetup.role(pRepository, Governance.stewardRole()));
		out.put("roles", roles);
		boolean published;
		boolean mayLaunch = false;
		try
		{
			final WorkflowEngine engine = WorkflowEngine.getFromRepository(pRepository, pSession);
			engine.getProcessLauncher(PublishedProcessKey.forName(Governance.CHANGE_WORKFLOW));
			published = true;
			mayLaunch = engine.isUserAuthorizedToLaunch(PublishedProcessKey.forName(Governance.CHANGE_WORKFLOW));
		}
		catch (final RuntimeException ex)
		{
			published = false;
		}
		out.put("workflow", Governance.CHANGE_WORKFLOW);
		out.put("workflowPublished", Boolean.valueOf(published));
		out.put("youMayRequest", Boolean.valueOf(mayLaunch));
		out.put("youAreSteward", Boolean.valueOf(Governance.isSteward(pSession)));
		return out;
	}

	/** {name, exists} or exists null when the built-in directory is not in use. */
	static Map<String, Object> role(final Repository pRepository, final String pName)
	{
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("name", pName);
		final AdaptationTable table = GovernanceSetup.rolesTable(pRepository);
		out.put("exists", table == null ? null : Boolean.valueOf(table.lookupAdaptationByPrimaryKey(table.computePrimaryKey(new Object[] { pName })) != null));
		return out;
	}

	static AdaptationTable rolesTable(final Repository pRepository)
	{
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(GovernanceSetup.DIRECTORY));
		final Adaptation directory = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(GovernanceSetup.DIRECTORY));
		return directory == null ? null : directory.getTable(GovernanceSetup.ROLES);
	}

	/** Creates the steward role when it is missing (administrators only). */
	public static Map<String, Object> install(final Repository pRepository, final Session pSession)
	{
		if (!pSession.isUserInRole(Profile.ADMINISTRATOR))
		{
			throw new HubData.Refused(403, "Only an administrator can install the governance roles");
		}
		final AdaptationTable table = GovernanceSetup.rolesTable(pRepository);
		if (table == null)
		{
			throw new HubData.Refused(409, "EBX does not use its built-in directory here: create the role " + Governance.stewardRole() + " in your directory");
		}
		final Map<String, Object> created = new LinkedHashMap<String, Object>();
		for (final String name : new String[] { Governance.stewardRole() })
		{
			if (table.lookupAdaptationByPrimaryKey(table.computePrimaryKey(new Object[] { name })) != null)
			{
				created.put(name, "present");
				continue;
			}
			final ProcedureResult done = ProgrammaticService.createForSession(pSession, table.getContainerAdaptation().getHome()).execute(pProcedure -> {
				pProcedure.setAllPrivileges(true);
				final ValueContextForUpdate value = pProcedure.getContextForNewOccurrence(table);
				value.setValue(name, Path.parse("./name"));
				pProcedure.doCreateOccurrence(value, table);
			});
			if (done.hasFailed())
			{
				throw new HubData.Refused(500, "Creating the role " + name + " failed: " + done.getExceptionFullMessage(Locale.ENGLISH));
			}
			created.put(name, "created");
		}
		final Map<String, Object> out = GovernanceSetup.status(pRepository, pSession);
		out.put("roles.installed", created);
		out.put("note", "Add the approvers to the role " + Governance.stewardRole() + ". Administrators can always approve; anybody who may read the hub may request a change.");
		return out;
	}
}
