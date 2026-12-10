package com.on.ebx.refdata.governance;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import com.on.ebx.refdata.core.Checks;
import com.on.ebx.refdata.core.HubData;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.Session;
import com.orchestranetworks.ui.UIHttpManagerComponent;
import com.orchestranetworks.workflow.ProcessLauncher;
import com.orchestranetworks.workflow.ProcessLauncherResult;
import com.orchestranetworks.workflow.PublishedProcessKey;
import com.orchestranetworks.workflow.WorkItemKey;
import com.orchestranetworks.workflow.WorkflowEngine;

/**
 * Starts a change request on the hub: the workflow {@value Governance#CHANGE_WORKFLOW} works in a child dataspace, asks
 * the requester to make the change (or to enter the new record), checks the data is valid, has a steward approve it with
 * the comparison and the impact in front of them, then merges it into the master. Four kinds: {@code create},
 * {@code edit}, {@code retire} (status Retired, valid to today, optionally a successor) and {@code delete} (refused upfront
 * when the record is still used).
 */
public final class ChangeRequests
{
	public static final String[] ACTIONS = { "create", "edit", "retire", "delete", "review" };

	private ChangeRequests()
	{
	}

	/**
	 * Launches the request with the caller's session and allocates its first work item to the caller.
	 *
	 * @param pUiBase the EBX user interface base URI ({@code https://host/ebx/}), to build the link to the work item
	 * @return {processInstance, workItem, url, action, table, key, impact}
	 */
	public static Map<String, Object> launch(final Session pSession, final Repository pRepository, final Locale pLocale, final HubData pHub,
		final String pAction, final String pTable, final String pKey, final String pReason, final String pUiBase)
	{
		if (pAction == null || !java.util.Arrays.asList(ChangeRequests.ACTIONS).contains(pAction))
		{
			throw new HubData.Refused(400, "action must be one of create, edit, retire, delete, review");
		}
		if (pReason != null && pReason.length() > 2000)
		{
			throw new HubData.Refused(400, "The reason is limited to 2,000 characters");
		}
		final AdaptationTable table = pHub.table(pTable);
		Adaptation record = null;
		String reviewXpath = null;
		String reviewImpact = null;
		if ("review".equals(pAction))
		{
			// review of a crosswalk: pKey is the application domain; the work item opens its pending proposals
			if (!"XwApplicationValue".equals(pTable) || pKey == null || !pKey.matches("[A-Za-z0-9][A-Za-z0-9_.\\-]{0,63}"))
			{
				throw new HubData.Refused(400, "A review names an application domain of the crosswalk");
			}
			final String filter = "./domain='" + pKey + "' and (./status='Proposed' or ./status='Unmapped')";
			final int pending = pHub.count(table, filter);
			if (pending == 0)
			{
				throw new HubData.Refused(409, pKey + " has nothing waiting for review");
			}
			reviewXpath = table.getTablePath().format() + "[" + filter + "]";
			reviewImpact = pending + " application value" + (pending == 1 ? "" : "s") + " to review";
		}
		else if (!"create".equals(pAction))
		{
			if (pKey == null || !Checks.matches(Checks.CODE, pKey))
			{
				throw new HubData.Refused(400, "A key is required for " + pAction);
			}
			record = pHub.record(table, pKey);
			if (record == null)
			{
				throw new HubData.Refused(404, "No record " + pKey + " in " + pTable);
			}
		}
		String impact = "";
		if (record != null)
		{
			if ("delete".equals(pAction))
			{
				final int used = WhereUsed.count(record);
				if (used > 0)
				{
					throw new HubData.Refused(409, "Cannot request the deletion of " + record.getLabelOrName(pLocale) + ": it is " + WhereUsed.summary(record, 4)
						+ ". Change or remove those references first, or request its retirement.");
				}
			}
			impact = WhereUsed.summary(record, 6);
		}
		final WorkflowEngine engine = WorkflowEngine.getFromRepository(pRepository, pSession);
		final PublishedProcessKey published = PublishedProcessKey.forName(Governance.CHANGE_WORKFLOW);
		final ProcessLauncher launcher;
		try
		{
			launcher = engine.getProcessLauncher(published);
		}
		catch (final RuntimeException ex)
		{
			throw new HubData.Refused(503, "The change request workflow is not published on this server: run Setup › Governance");
		}
		if (!engine.isUserAuthorizedToLaunch(published))
		{
			throw new HubData.Refused(403, "You may not start a change request on this server: ask an administrator");
		}
		if (reviewImpact != null)
		{
			impact = reviewImpact;
		}
		final String what = reviewXpath != null ? "crosswalk " + pKey : table.getTableNode().getLabel(pLocale) + (record == null ? "" : " " + record.getLabelOrName(pLocale));
		final String title = ChangeRequests.verb(pAction) + " " + what;
		launcher.setLabel(UserMessage.createInfo(title));
		launcher.setDescription(UserMessage.createInfo((pReason == null || pReason.trim().isEmpty() ? "" : pReason.trim() + " · ") + "requested by "
			+ pSession.getUserReference().getUserId() + (impact.isEmpty() ? "" : " · " + impact)));
		launcher.setInputParameter("action", pAction);
		launcher.setInputParameter("dataspace", pHub.dataset().getHome().getKey().getName());
		launcher.setInputParameter("dataset", pHub.dataset().getAdaptationName().getStringName());
		launcher.setInputParameter("table", table.getTablePath().format());
		launcher.setInputParameter("recordXpath", reviewXpath != null ? reviewXpath : record == null ? "" : record.toXPathExpression());
		launcher.setInputParameter("recordLabel", what);
		launcher.setInputParameter("reason", pReason == null ? "" : pReason.trim());
		launcher.setInputParameter("requester", pSession.getUserReference().getUserId());
		launcher.setInputParameter("impact", impact.isEmpty() ? "new record" : impact);
		final ProcessLauncherResult result;
		try
		{
			result = launcher.launchProcessWithResult();
		}
		catch (final OperationException ex)
		{
			throw new HubData.Refused(500, "The change request could not start: " + ex.getMessage());
		}
		final Map<String, Object> out = new LinkedHashMap<String, Object>();
		out.put("processInstance", result.getProcessInstanceKey() == null ? null : result.getProcessInstanceKey().format());
		out.put("action", pAction);
		out.put("table", table.getTablePath().getLastStep().format());
		out.put("key", reviewXpath != null ? pKey : record == null ? null : record.getOccurrencePrimaryKey().format());
		out.put("title", title);
		out.put("impact", impact);
		final WorkItemKey item = result.getWorkItemKey();
		if (item != null)
		{
			try
			{
				engine.allocateWorkItemToMyself(item);
			}
			catch (final OperationException | RuntimeException ex)
			{
				// already allocated (or offered only): the link still opens it from the inbox
			}
			out.put("workItem", item.format());
			if (pUiBase != null)
			{
				final UIHttpManagerComponent link = UIHttpManagerComponent.createWithBaseURI(pUiBase);
				link.selectWorkItem(true, item);
				out.put("url", link.getURIWithParameters());
			}
		}
		return out;
	}

	static String verb(final String pAction)
	{
		switch (pAction)
		{
		case "create":
			return "New";
		case "edit":
			return "Change";
		case "retire":
			return "Retire";
		case "review":
			return "Review";
		default:
			return "Delete";
		}
	}
}
