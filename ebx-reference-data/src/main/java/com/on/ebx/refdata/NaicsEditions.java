package com.on.ebx.refdata;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.on.ebx.refdata.core.HubData;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationReference;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.SchemaLocation;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.Session;

/**
 * Adds the NAICS 2017 and 2022 editions and the five-edition crosswalk next to the 2002, 2007 and 2012 ones: datasets
 * NAICS_2017 and NAICS_2022 on the data model of NAICS_2012 (same sectors, subsectors, industry groups, industries and
 * national industries), and NAICS_Crosswalk_2002_2022 on the model packaged here (NAICSCrosswalk5.xsd). Creates what is
 * missing, never touches what exists; the rows are loaded afterwards (Setup, or the Data Services REST API).
 * Administrators only.
 */
public final class NaicsEditions
{
	public static final String DATASPACE = "NAICS";
	public static final String[] EDITIONS = { "NAICS_2017", "NAICS_2022" };
	public static final String CROSSWALK = "NAICS_Crosswalk_2002_2022";
	static final String CROSSWALK_MODEL = "/WEB-INF/ebx/schemas/NAICSCrosswalk5.xsd";

	private NaicsEditions()
	{
	}

	public static Map<String, Object> install(final Repository pRepository, final Session pSession)
	{
		if (!pSession.isUserInRole(Profile.ADMINISTRATOR))
		{
			throw new HubData.Refused(403, "Only an administrator adds datasets");
		}
		final AdaptationHome home = pRepository.lookupHome(HomeKey.forBranchName(NaicsEditions.DATASPACE));
		if (home == null)
		{
			throw new HubData.Refused(404, "No NAICS dataspace on this server");
		}
		final Adaptation template = home.findAdaptationOrNull(AdaptationName.forName("NAICS_2012"));
		if (template == null)
		{
			throw new HubData.Refused(404, "No NAICS_2012 dataset to take the data model from");
		}
		final List<String> created = new ArrayList<String>();
		final List<String> present = new ArrayList<String>();
		final ProcedureResult result = ProgrammaticService.createForSession(pSession, home).execute(pContext -> {
			pContext.setAllPrivileges(true);
			for (final String name : NaicsEditions.EDITIONS)
			{
				if (home.findAdaptationOrNull(AdaptationName.forName(name)) != null)
				{
					present.add(name);
					continue;
				}
				final Adaptation d = pContext.doCreateRoot(template.getSchemaLocation(), AdaptationReference.forPersistentName(name), Profile.ADMINISTRATOR);
				pContext.setInstanceLabel(d, UserMessage.createInfo(name.replace('_', ' ')));
				created.add(name);
			}
			if (home.findAdaptationOrNull(AdaptationName.forName(NaicsEditions.CROSSWALK)) != null)
			{
				present.add(NaicsEditions.CROSSWALK);
			}
			else
			{
				final Adaptation d = pContext.doCreateRoot(SchemaLocation.forPathInModule(NaicsEditions.CROSSWALK_MODEL, RefDataPaths.MODULE),
					AdaptationReference.forPersistentName(NaicsEditions.CROSSWALK), Profile.ADMINISTRATOR);
				pContext.setInstanceLabel(d, UserMessage.createInfo("NAICS Crosswalk 2002-2022"));
				created.add(NaicsEditions.CROSSWALK);
			}
		});
		if (result.hasFailed())
		{
			throw new HubData.Refused(500, "NAICS editions not created: " + result.getExceptionFullMessage(java.util.Locale.ENGLISH));
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("dataspace", NaicsEditions.DATASPACE);
		out.put("created", created);
		out.put("alreadyPresent", present);
		out.put("model", String.valueOf(template.getSchemaLocation()));
		return out;
	}
}
