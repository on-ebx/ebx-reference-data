package com.on.ebx.refdata;

import java.util.Locale;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationReference;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.HomeCreationSpec;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.SchemaLocation;
import com.orchestranetworks.service.LoggingCategory;
import com.orchestranetworks.service.Procedure;
import com.orchestranetworks.service.ProcedureContext;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;

/**
 * Creates the ReferenceData dataspace (child of Reference) and the ReferenceDataHub dataset on the packaged data
 * model, when they do not exist. It never modifies an existing dataspace or dataset: an environment where the hub
 * was built by hand (for instance on a data model of the Data Model Assistant) keeps its own.
 *
 * <p>{@code -Debx.refdata.install=false} disables it.
 */
public final class RefDataInstaller
{
	private RefDataInstaller()
	{
	}

	public static void install(final Repository pRepository, final Session pSession, final String pModuleName, final LoggingCategory pLog)
	{
		if ("false".equalsIgnoreCase(System.getProperty("ebx.refdata.install", "true").trim()))
		{
			pLog.info("[refdata] installation disabled (ebx.refdata.install=false)");
			return;
		}
		RefDataInstaller.ensure(pRepository, pSession, pModuleName, pLog, RefDataPaths.DATASPACE, "Reference data", RefDataPaths.DATASET,
			"Reference Data Hub", RefDataPaths.MODEL_PATH, "; open the hub and run Setup to load the reference data");
		if (com.on.ebx.refdata.core.Usage.enabled())
		{
			RefDataInstaller.ensure(pRepository, pSession, pModuleName, pLog, RefDataPaths.USAGE_DATASPACE, "Reference data usage",
				RefDataPaths.USAGE_DATASET, "Reference Data Hub usage", RefDataPaths.USAGE_MODEL_PATH, "; calls to the hub are recorded there");
		}
	}

	/** Creates a dataspace (child of Reference) and a dataset on a packaged model, when absent; never changes existing ones. */
	static void ensure(final Repository pRepository, final Session pSession, final String pModuleName, final LoggingCategory pLog,
		final String pDataspace, final String pDataspaceLabel, final String pDataset, final String pDatasetLabel, final String pModelPath,
		final String pNext)
	{
		try
		{
			AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(pDataspace));
			if (home == null)
			{
				final HomeCreationSpec spec = new HomeCreationSpec();
				spec.setKey(HomeKey.forBranchName(pDataspace));
				spec.setParent(pRepository.getReferenceBranch());
				spec.setOwner(Profile.ADMINISTRATOR);
				spec.setLabel(UserMessage.createInfo(pDataspaceLabel));
				home = pRepository.createHome(spec, pSession);
				pLog.info("[refdata] dataspace " + pDataspace + " created");
			}
			final Adaptation existing = home.findAdaptationOrNull(AdaptationName.forName(pDataset));
			if (existing != null)
			{
				pLog.info("[refdata] dataset " + pDataset + " already present, left unchanged");
				return;
			}
			final ProcedureResult result = ProgrammaticService.createForSession(pSession, home).execute(new Procedure()
			{
				@Override
				public void execute(final ProcedureContext pContext) throws Exception
				{
					pContext.setAllPrivileges(true);
					final Adaptation created = pContext.doCreateRoot(SchemaLocation.forPathInModule(pModelPath, pModuleName),
						AdaptationReference.forPersistentName(pDataset), Profile.ADMINISTRATOR);
					pContext.setInstanceLabel(created, UserMessage.createInfo(pDatasetLabel));
				}
			});
			if (result.hasFailed())
			{
				pLog.error("[refdata] dataset " + pDataset + " not created: " + result.getExceptionFullMessage(Locale.ENGLISH));
				return;
			}
			pLog.info("[refdata] dataset " + pDataset + " created on " + pModelPath + pNext);
		}
		catch (final Exception ex)
		{
			pLog.error("[refdata] installation of " + pDataset + " failed: " + ex);
		}
	}
}
