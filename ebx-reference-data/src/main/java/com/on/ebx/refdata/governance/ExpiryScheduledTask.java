package com.on.ebx.refdata.governance;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.scheduler.ScheduledExecutionContext;
import com.orchestranetworks.scheduler.ScheduledTask;
import com.orchestranetworks.service.OperationException;

/**
 * EBX scheduler task: retires the expired records of the hub (see {@link Expiry}). Declare it in Administration ›
 * Scheduler with a daily cron and a user who is a reference data steward. Parameters: dataspace (ReferenceData),
 * dataset (ReferenceDataHub), dryRun (false).
 */
public final class ExpiryScheduledTask extends ScheduledTask
{
	private String dataspace = "ReferenceData";
	private String dataset = "ReferenceDataHub";
	private boolean dryRun;

	public void setDataspace(final String p)
	{
		this.dataspace = p;
	}

	public String getDataspace()
	{
		return this.dataspace;
	}

	public void setDataset(final String p)
	{
		this.dataset = p;
	}

	public String getDataset()
	{
		return this.dataset;
	}

	public void setDryRun(final boolean p)
	{
		this.dryRun = p;
	}

	public boolean isDryRun()
	{
		return this.dryRun;
	}

	@Override
	public void execute(final ScheduledExecutionContext pContext) throws OperationException
	{
		final AdaptationHome home = pContext.getRepository().lookupHome(HomeKey.forBranchName(this.dataspace));
		final Adaptation ds = home == null ? null : home.findAdaptationOrNull(AdaptationName.forName(this.dataset));
		if (ds == null)
		{
			throw OperationException.createError("No dataset " + this.dataspace + " / " + this.dataset);
		}
		pContext.setExecutionInformation(String.valueOf(Expiry.run(ds, pContext.getSession(), this.dryRun)));
	}
}
