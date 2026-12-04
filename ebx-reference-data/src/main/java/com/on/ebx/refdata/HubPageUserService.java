package com.on.ebx.refdata;

import com.orchestranetworks.ui.selection.DatasetEntitySelection;
import com.orchestranetworks.userservice.UserService;
import com.orchestranetworks.userservice.UserServiceDisplayConfigurator;
import com.orchestranetworks.userservice.UserServiceEventOutcome;
import com.orchestranetworks.userservice.UserServiceObjectContextBuilder;
import com.orchestranetworks.userservice.UserServiceProcessEventOutcomeContext;
import com.orchestranetworks.userservice.UserServiceSetupDisplayContext;
import com.orchestranetworks.userservice.UserServiceSetupObjectContext;
import com.orchestranetworks.userservice.UserServiceValidateContext;

/**
 * Shows the hub page in the service area. The page talks to EBX through Data Services and the connector
 * accelerator's REST API with the user's own session, so it sees and changes only what the user may.
 */
public final class HubPageUserService implements UserService<DatasetEntitySelection>
{
	private final String hash;
	private final String title;

	HubPageUserService(final String pHash, final String pTitle)
	{
		this.hash = pHash;
		this.title = pTitle;
	}

	@Override
	public void setupObjectContext(final UserServiceSetupObjectContext<DatasetEntitySelection> pContext, final UserServiceObjectContextBuilder pBuilder)
	{
		// no object: the page is read and written through REST
	}

	@Override
	public void setupDisplay(final UserServiceSetupDisplayContext<DatasetEntitySelection> pContext, final UserServiceDisplayConfigurator pConfigurator)
	{
		pConfigurator.setTitle(this.title);
		final String dataspace = pContext.getEntitySelection().getDataset().getHome().getKey().getName();
		final String dataset = pContext.getEntitySelection().getDataset().getAdaptationName().getStringName();
		final String src = RefDataPaths.HUB_PAGE + "?v=" + RefDataVersion.BUILD + "&ds=" + HubPageUserService.url(dataspace) + "&dataset="
			+ HubPageUserService.url(dataset) + (this.hash.isEmpty() ? "" : "#" + this.hash);
		pConfigurator.setContent((com.orchestranetworks.userservice.UserServiceRawPane) (pPaneContext, pWriter) -> {
			pWriter.add("<iframe title=\"Reference Data Hub\" src=\"" + src.replace("&", "&amp;") + "\" ");
			pWriter.add("style=\"border:0;display:block;width:100%;height:calc(100vh - 56px);min-height:600px\"></iframe>");
		});
	}

	@Override
	public void validate(final UserServiceValidateContext<DatasetEntitySelection> pContext)
	{
	}

	@Override
	public UserServiceEventOutcome processEventOutcome(final UserServiceProcessEventOutcomeContext<DatasetEntitySelection> pContext,
		final UserServiceEventOutcome pOutcome)
	{
		return pOutcome;
	}

	private static String url(final String pValue)
	{
		try
		{
			return java.net.URLEncoder.encode(pValue, "UTF-8");
		}
		catch (final java.io.UnsupportedEncodingException ex)
		{
			return pValue;
		}
	}
}
