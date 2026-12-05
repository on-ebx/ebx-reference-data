package com.on.ebx.refdata.governance;

import java.util.Date;
import java.util.Locale;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.adaptation.AdaptationHome;
import com.onwbp.adaptation.AdaptationName;
import com.onwbp.adaptation.AdaptationTable;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.instance.HomeCreationSpec;
import com.orchestranetworks.instance.HomeKey;
import com.orchestranetworks.instance.Repository;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.OperationException;
import com.orchestranetworks.service.ProcedureResult;
import com.orchestranetworks.service.Profile;
import com.orchestranetworks.service.ProgrammaticService;
import com.orchestranetworks.service.ValueContextForUpdate;
import com.orchestranetworks.workflow.ScriptTaskBean;
import com.orchestranetworks.workflow.ScriptTaskBeanContext;

/**
 * First step of a change request: creates the child dataspace the change is made in (owned by the requester, closed when
 * the request ends), then, for a retirement, marks the record Retired valid to today, and for a deletion, deletes it there
 * (the delete guard refuses when the record is still used: the request is then marked blocked and ends without a change).
 * Outputs: childDataspace, isCreate, isDelete, blocked ("true"/"false"), outcome.
 */
public final class ChangeRequestPrepareBean extends ScriptTaskBean
{
	static final Path LIFECYCLE_STATUS = Path.parse("./lifecycle/status");
	static final Path LIFECYCLE_VALID_TO = Path.parse("./lifecycle/validTo");

	private String action;
	private String dataspace;
	private String dataset;
	private String table;
	private String recordXpath;
	private String recordLabel;
	private String requester;
	private String childDataspace;
	private String isCreate;
	private String isDelete;
	private String blocked;
	private String outcome;

	@Override
	public void executeScript(final ScriptTaskBeanContext pContext) throws OperationException
	{
		final Repository repository = pContext.getRepository();
		final AdaptationHome parent = repository.lookupHome(HomeKey.forBranchName(this.dataspace));
		if (parent == null)
		{
			throw OperationException.createError("No dataspace " + this.dataspace);
		}
		final String name = "RefDataCR-" + pContext.getProcessInstanceKey().getId();
		final HomeCreationSpec spec = new HomeCreationSpec();
		spec.setParent(parent);
		spec.setKey(HomeKey.forBranchName(name));
		spec.setHomeToCopyPermissionsFrom(parent);
		if (this.requester != null && !this.requester.isEmpty())
		{
			spec.setOwner(Profile.forUser(this.requester));
		}
		spec.setLabel(UserMessage.createInfo("Change request: " + ChangeRequests.verb(this.action) + " " + (this.recordLabel == null ? "" : this.recordLabel)));
		final AdaptationHome child = repository.createHome(spec, pContext.getSession());
		pContext.registerDataSpaceToCloseOnProcessInstanceTermination(com.orchestranetworks.instance.BranchKey.forBranchName(name));
		this.childDataspace = name;
		this.isCreate = String.valueOf("create".equals(this.action));
		this.isDelete = String.valueOf("delete".equals(this.action));
		this.blocked = "false";
		this.outcome = "";
		if ("retire".equals(this.action) || "delete".equals(this.action))
		{
			final Adaptation ds = child.findAdaptationOrNull(AdaptationName.forName(this.dataset));
			final AdaptationTable tbl = ds == null ? null : ds.getTable(Path.parse(this.table));
			final Adaptation record = tbl == null || this.recordXpath == null || this.recordXpath.isEmpty() ? null
				: ds.getTable(Path.parse(this.table)).lookupFirstRecordMatchingPredicate(this.predicateOf(this.recordXpath));
			if (record == null)
			{
				this.blocked = "true";
				this.outcome = "The record no longer exists";
				return;
			}
			if ("delete".equals(this.action) && WhereUsed.count(record) > 0)
			{
				this.blocked = "true";
				this.outcome = "Not deleted: " + record.getLabelOrName(Locale.ENGLISH) + " is " + WhereUsed.summary(record, 4);
				return;
			}
			final ProcedureResult done = ProgrammaticService.createForSession(pContext.getSession(), child).execute(pProcedure -> {
				pProcedure.setAllPrivileges(true);
				if ("delete".equals(this.action))
				{
					pProcedure.doDelete(record.getAdaptationName(), false);
				}
				else if (tbl.getTableOccurrenceRootNode().getNode(ChangeRequestPrepareBean.LIFECYCLE_STATUS) != null)
				{
					final ValueContextForUpdate value = pProcedure.getContext(record.getAdaptationName());
					value.setValue("Retired", ChangeRequestPrepareBean.LIFECYCLE_STATUS);
					value.setValue(new Date(), ChangeRequestPrepareBean.LIFECYCLE_VALID_TO);
					pProcedure.doModifyContent(record, value);
				}
			});
			if (done.hasFailed())
			{
				this.blocked = "true";
				this.outcome = "Not applied: " + done.getExceptionFullMessage(Locale.ENGLISH);
			}
		}
	}

	/** The predicate of an XPath expression {@code /root/T[./k='v']}: {@code ./k='v'}. */
	String predicateOf(final String pXpath)
	{
		final int open = pXpath.indexOf('[');
		return open < 0 || !pXpath.endsWith("]") ? pXpath : pXpath.substring(open + 1, pXpath.length() - 1);
	}

	public void setAction(final String pAction) { this.action = pAction; }
	public void setDataspace(final String pDataspace) { this.dataspace = pDataspace; }
	public void setDataset(final String pDataset) { this.dataset = pDataset; }
	public void setTable(final String pTable) { this.table = pTable; }
	public void setRecordXpath(final String pRecordXpath) { this.recordXpath = pRecordXpath; }
	public void setRecordLabel(final String pRecordLabel) { this.recordLabel = pRecordLabel; }
	public void setRequester(final String pRequester) { this.requester = pRequester; }
	public String getChildDataspace() { return this.childDataspace; }
	public String getIsCreate() { return this.isCreate; }
	public String getIsDelete() { return this.isDelete; }
	public String getBlocked() { return this.blocked; }
	public String getOutcome() { return this.outcome; }
}
