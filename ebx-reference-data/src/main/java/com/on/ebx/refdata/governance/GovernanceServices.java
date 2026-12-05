package com.on.ebx.refdata.governance;

import java.util.ArrayList;
import java.util.List;

import com.on.ebx.refdata.RefDataModuleRegistration;
import com.on.ebx.refdata.RefDataPaths;
import com.on.ebx.refdata.RefDataVersion;
import com.onwbp.adaptation.Adaptation;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.ServiceKey;
import com.orchestranetworks.ui.selection.RecordEntitySelection;
import com.orchestranetworks.ui.selection.TableEntitySelection;
import com.orchestranetworks.ui.selection.TableViewEntitySelection;
import com.orchestranetworks.userservice.UserService;
import com.orchestranetworks.userservice.UserServiceDisplayConfigurator;
import com.orchestranetworks.userservice.UserServiceEventOutcome;
import com.orchestranetworks.userservice.UserServiceObjectContextBuilder;
import com.orchestranetworks.userservice.UserServiceProcessEventOutcomeContext;
import com.orchestranetworks.userservice.UserServiceRawPane;
import com.orchestranetworks.userservice.UserServiceSetupDisplayContext;
import com.orchestranetworks.userservice.UserServiceSetupObjectContext;
import com.orchestranetworks.userservice.UserServiceValidateContext;
import com.orchestranetworks.userservice.declaration.ActivationContextOnRecord;
import com.orchestranetworks.userservice.declaration.ActivationContextOnTableView;
import com.orchestranetworks.userservice.declaration.ActivationContextWithSchemaNodeSet;
import com.orchestranetworks.userservice.declaration.UserServiceDeclaration;
import com.orchestranetworks.userservice.declaration.UserServicePropertiesDefinitionContext;
import com.orchestranetworks.userservice.declaration.WebComponentDeclarationContext;
import com.orchestranetworks.userservice.permission.ServicePermissionRule;
import com.orchestranetworks.userservice.permission.UserServicePermission;

/**
 * The governance buttons of every hub table: on the table, <i>Request a new record</i>; on a record, <i>Request a
 * change</i>, <i>Request retirement</i>, <i>Request deletion</i> and <i>Where used</i>. Each opens the change page
 * ({@code www/refhub/change.html}) with the table and record, which shows the impact first and starts the change request.
 * The table toolbars of the hub's model ({@code ReferenceDataHub_toolbars.xml}) place them; they are also in the Actions menus.
 */
public final class GovernanceServices
{
	static final String PAGE = "/ebx-reference-data/www/refhub/change.html";

	private GovernanceServices()
	{
	}

	public static List<UserServiceDeclaration<?, ?>> all()
	{
		final List<UserServiceDeclaration<?, ?>> out = new ArrayList<UserServiceDeclaration<?, ?>>();
		out.add(new OnTable("ChangeCreate", "create", "Request a new record",
			"Proposes a new record through a change request: entered in a separate dataspace, checked, approved by a steward, then published."));
		out.add(new OnRecord("ChangeEdit", "edit", "Request a change",
			"Shows where the record is used, then proposes a change through a change request approved by a steward."));
		out.add(new OnRecord("ChangeRetire", "retire", "Request retirement",
			"Proposes to retire the record (status Retired, valid to today, optionally replaced by another): it stays for the records that use it."));
		out.add(new OnRecord("ChangeDelete", "delete", "Request deletion",
			"Shows where the record is used; a record still used cannot be deleted, only retired. Otherwise proposes the deletion to a steward."));
		out.add(new OnRecord("WhereUsed", "whereused", "Where used", "Every record that uses this one, in the hub and in the other data models."));
		return out;
	}

	/** Offered on the hub's tables except its own source catalogue; disabled inside a change request's dataspace. */
	static <S extends TableEntitySelection> void activate(final ActivationContextWithSchemaNodeSet<S> pContext, final boolean pWriteAction)
	{
		pContext.setActivationRule(pRule -> {
			final Adaptation dataset = pRule.getDataset();
			return dataset != null && dataset.getSchemaNode().getNode(Path.parse(RefDataPaths.SOURCE_TABLE)) != null;
		});
		pContext.includeAllSchemaNodes();
		pContext.excludeSchemaNodesMatching(Path.parse(RefDataPaths.SOURCE_TABLE));
		if (pWriteAction)
		{
			pContext.setPermissionRule((ServicePermissionRule<S>) pRule -> {
				final String home = pRule.getEntitySelection().getDataset().getHome().getKey().getName();
				return home.startsWith("RefDataCR-") ? UserServicePermission.getDisabled(UserMessage.createInfo("You are in a change request: change the data directly here."))
					: UserServicePermission.getEnabled();
			});
		}
	}

	static void properties(final UserServicePropertiesDefinitionContext pContext, final String pLabel, final String pDescription)
	{
		pContext.setGroup(RefDataModuleRegistration.SERVICE_GROUP);
		pContext.setLabel(UserMessage.createInfo(pLabel));
		pContext.setDescription(UserMessage.createInfo(pDescription));
	}

	static final class OnTable implements UserServiceDeclaration.OnTableView
	{
		final String name;
		final String action;
		final String label;
		final String description;

		OnTable(final String pName, final String pAction, final String pLabel, final String pDescription)
		{
			this.name = pName;
			this.action = pAction;
			this.label = pLabel;
			this.description = pDescription;
		}

		@Override
		public ServiceKey getServiceKey()
		{
			return ServiceKey.forModuleServiceName(RefDataPaths.MODULE, this.name);
		}

		@Override
		public UserService<TableViewEntitySelection> createUserService()
		{
			return new Page<TableViewEntitySelection>(this.action, this.label);
		}

		@Override
		public void defineActivation(final ActivationContextOnTableView pContext)
		{
			GovernanceServices.activate(pContext, true);
		}

		@Override
		public void defineProperties(final UserServicePropertiesDefinitionContext pContext)
		{
			GovernanceServices.properties(pContext, this.label, this.description);
		}

		@Override
		public void declareWebComponent(final WebComponentDeclarationContext pContext)
		{
			pContext.setAvailableAsToolbarAction(true);
		}
	}

	static final class OnRecord implements UserServiceDeclaration.OnRecord
	{
		final String name;
		final String action;
		final String label;
		final String description;

		OnRecord(final String pName, final String pAction, final String pLabel, final String pDescription)
		{
			this.name = pName;
			this.action = pAction;
			this.label = pLabel;
			this.description = pDescription;
		}

		@Override
		public ServiceKey getServiceKey()
		{
			return ServiceKey.forModuleServiceName(RefDataPaths.MODULE, this.name);
		}

		@Override
		public UserService<RecordEntitySelection> createUserService()
		{
			return new Page<RecordEntitySelection>(this.action, this.label);
		}

		@Override
		public void defineActivation(final ActivationContextOnRecord pContext)
		{
			GovernanceServices.activate(pContext, !"whereused".equals(this.action));
		}

		@Override
		public void defineProperties(final UserServicePropertiesDefinitionContext pContext)
		{
			GovernanceServices.properties(pContext, this.label, this.description);
		}

		@Override
		public void declareWebComponent(final WebComponentDeclarationContext pContext)
		{
			pContext.setAvailableAsToolbarAction(true);
		}
	}

	/** The change page in the service area, for the selected table or record. */
	static final class Page<S extends TableEntitySelection> implements UserService<S>
	{
		final String action;
		final String title;

		Page(final String pAction, final String pTitle)
		{
			this.action = pAction;
			this.title = pTitle;
		}

		@Override
		public void setupObjectContext(final UserServiceSetupObjectContext<S> pContext, final UserServiceObjectContextBuilder pBuilder)
		{
		}

		@Override
		public void setupDisplay(final UserServiceSetupDisplayContext<S> pContext, final UserServiceDisplayConfigurator pConfigurator)
		{
			final S selection = pContext.getEntitySelection();
			final Adaptation record = selection instanceof RecordEntitySelection ? ((RecordEntitySelection) selection).getRecord() : null;
			pConfigurator.setTitle(this.title + (record == null ? "" : ": " + record.getLabelOrName(pContext.getSession().getLocale())));
			final String src = GovernanceServices.PAGE + "?v=" + RefDataVersion.BUILD + "&action=" + this.action + "&ds="
				+ GovernanceServices.url(selection.getDataset().getHome().getKey().getName()) + "&dataset="
				+ GovernanceServices.url(selection.getDataset().getAdaptationName().getStringName()) + "&table="
				+ GovernanceServices.url(selection.getTable().getTablePath().getLastStep().format())
				+ (record == null ? "" : "&key=" + GovernanceServices.url(record.getOccurrencePrimaryKey().format()));
			pConfigurator.setContent((UserServiceRawPane) (pPaneContext, pWriter) -> {
				pWriter.add("<iframe title=\"" + this.title + "\" src=\"" + src.replace("&", "&amp;") + "\" ");
				pWriter.add("style=\"border:0;display:block;width:100%;height:calc(100vh - 56px);min-height:520px\"></iframe>");
			});
		}

		@Override
		public void validate(final UserServiceValidateContext<S> pContext)
		{
		}

		@Override
		public UserServiceEventOutcome processEventOutcome(final UserServiceProcessEventOutcomeContext<S> pContext, final UserServiceEventOutcome pOutcome)
		{
			return pOutcome;
		}
	}

	static String url(final String pValue)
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
