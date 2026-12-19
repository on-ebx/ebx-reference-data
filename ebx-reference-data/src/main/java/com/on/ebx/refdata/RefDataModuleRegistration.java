package com.on.ebx.refdata;

import jakarta.servlet.annotation.WebListener;

import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.module.ModuleContextOnRepositoryStartup;
import com.orchestranetworks.module.ModuleRegistrationListener;
import com.orchestranetworks.module.ModuleServiceRegistrationContext;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ServiceGroupKey;

/**
 * Registration of the ebx-reference-data module.
 * <ul>
 * <li>Services: one dataset service per view of the hub page (home, map, currencies, rates, languages,
 * classifications, substances and products) and the "Seed reference data" service. They are offered on any
 * dataset that has a {@code /root/ReferenceSource} table, so they also work on a hub built before this module.</li>
 * <li>Repository startup: the ReferenceData dataspace and the ReferenceDataHub dataset are created when absent
 * ({@link RefDataInstaller}); the "Reference Data Hub" perspective is created when absent
 * ({@link PerspectiveInstaller}). Nothing that exists is ever modified.</li>
 * </ul>
 * The connector configuration, the digital-asset drives, the refresh workflow and the reference data itself are
 * installed by the Seed service, on demand, because they need the connector accelerator's REST API and a user session.
 */
@WebListener
public final class RefDataModuleRegistration extends ModuleRegistrationListener
{
	private static volatile com.orchestranetworks.instance.Repository repository;
	private static volatile com.orchestranetworks.service.Session usageSession;

	public static final ServiceGroupKey SERVICE_GROUP = ServiceGroupKey.forServiceGroupInModule(RefDataPaths.MODULE, "ReferenceData");

	/** The REST API ({@code /rest/v1}) and the MCP server ({@code /rest/mcp}), on the EBX REST Toolkit. */
	@Override
	public void handleContextInitialized(final com.orchestranetworks.module.ModuleInitializedContext pContext)
	{
		super.handleContextInitialized(pContext);
		pContext.registerRESTApplication(com.on.ebx.refdata.rest.RefDataRestApplication.class);
	}

	@Override
	public void handleRepositoryShutdown()
	{
		com.on.ebx.refdata.core.RefreshJobs.shutdown();
		com.on.ebx.refdata.core.Usage.stop(RefDataModuleRegistration.repository, RefDataModuleRegistration.usageSession);
		super.handleRepositoryShutdown();
	}

	@Override
	public void handleServiceRegistration(final ModuleServiceRegistrationContext pContext)
	{
		pContext.registerServiceGroup(RefDataModuleRegistration.SERVICE_GROUP, UserMessage.createInfo("Reference Data Hub"),
			UserMessage.createInfo("Views and setup of the Reference Data Hub"));
		for (final HubPageServiceDeclaration declaration : HubPageServiceDeclaration.all())
		{
			pContext.registerUserService(declaration);
		}
		// governance: request a new record, a change, a retirement, a deletion; where used
		for (final com.orchestranetworks.userservice.declaration.UserServiceDeclaration<?, ?> declaration : com.on.ebx.refdata.governance.GovernanceServices.all())
		{
			pContext.registerUserService(declaration);
		}
	}

	@Override
	public void handleRepositoryStartup(final ModuleContextOnRepositoryStartup pContext) throws OperationException
	{
		super.handleRepositoryStartup(pContext);
		RefDataInstaller.install(pContext.getRepository(), pContext.createSystemUserSession("reference-data"), pContext.getModuleName(),
			pContext.getLoggingCategory());
		PerspectiveInstaller.install(pContext.getRepository(), pContext.createSystemUserSession("reference-data-perspective"),
			pContext.getLoggingCategory());
		// usage statistics: the module's own bookkeeping, written with the module's session
		RefDataModuleRegistration.repository = pContext.getRepository();
		RefDataModuleRegistration.usageSession = pContext.createSystemUserSession("reference-data-usage");
		com.on.ebx.refdata.core.Usage.start(pContext.getRepository(), RefDataModuleRegistration.usageSession, pContext.getLoggingCategory());
		com.on.ebx.refdata.insight.Insight.registerLater(pContext.getLoggingCategory());
	}
}
