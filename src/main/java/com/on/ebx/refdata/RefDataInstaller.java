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
		try
		{
			AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(RefDataPaths.DATASPACE));
			if (home == null)
			{
				final HomeCreationSpec spec = new HomeCreationSpec();
				spec.setKey(HomeKey.forBranchName(RefDataPaths.DATASPACE));
				spec.setParent(pRepository.getReferenceBranch());
				spec.setOwner(Profile.ADMINISTRATOR);
				spec.setLabel(UserMessage.createInfo("Reference data"));
				home = pRepository.createHome(spec, pSession);
				pLog.info("[refdata] dataspace " + RefDataPaths.DATASPACE + " created");
			}
			final Adaptation existing = home.findAdaptationOrNull(AdaptationName.forName(RefDataPaths.DATASET));
			if (existing != null)
			{
				pLog.info("[refdata] dataset " + RefDataPaths.DATASET + " already present, left unchanged");
				return;
			}
			final ProcedureResult result = ProgrammaticService.createForSession(pSession, home).execute(new Procedure()
			{
				@Override
				public void execute(final ProcedureContext pContext) throws Exception
				{
					pContext.setAllPrivileges(true);
					final Adaptation created = pContext.doCreateRoot(SchemaLocation.forPathInModule(RefDataPaths.MODEL_PATH, pModuleName),
						AdaptationReference.forPersistentName(RefDataPaths.DATASET), Profile.ADMINISTRATOR);
					pContext.setInstanceLabel(created, UserMessage.createInfo("Reference Data Hub"));
				}
			});
			if (result.hasFailed())
			{
				pLog.error("[refdata] dataset " + RefDataPaths.DATASET + " not created: " + result.getExceptionFullMessage(Locale.ENGLISH));
				return;
			}
			pLog.info("[refdata] dataset " + RefDataPaths.DATASET + " created on " + RefDataPaths.MODEL_PATH
				+ "; open the hub and run Setup to load the reference data");
		}
		catch (final Exception ex)
		{
			pLog.error("[refdata] installation failed: " + ex);
		}
	}
}
