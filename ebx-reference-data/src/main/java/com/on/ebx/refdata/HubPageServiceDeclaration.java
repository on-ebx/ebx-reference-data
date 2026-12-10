package com.on.ebx.refdata;

import java.util.Arrays;
import java.util.List;

import com.onwbp.adaptation.Adaptation;
import com.onwbp.base.text.UserMessage;
import com.orchestranetworks.schema.Path;
import com.orchestranetworks.service.ServiceKey;
import com.orchestranetworks.ui.selection.DatasetEntitySelection;
import com.orchestranetworks.userservice.UserService;
import com.orchestranetworks.userservice.declaration.ActivationContextOnDataset;
import com.orchestranetworks.userservice.declaration.UserServiceDeclaration;
import com.orchestranetworks.userservice.declaration.UserServicePropertiesDefinitionContext;
import com.orchestranetworks.userservice.declaration.WebComponentDeclarationContext;

/**
 * A dataset service that opens one view of the hub page. Each view is its own service, so a perspective item
 * needs no parameter: {@code ebx-reference-data@HubMap} opens the world map, and so on.
 */
public final class HubPageServiceDeclaration implements UserServiceDeclaration.OnDataset
{
	private static final List<HubPageServiceDeclaration> ALL = Arrays.asList(
		new HubPageServiceDeclaration("Hub", "", "Reference Data Hub", "Sources, freshness and one-click refresh"),
		new HubPageServiceDeclaration("HubMap", "map", "World map", "Countries, subdivisions and their reference data on a map"),
		new HubPageServiceDeclaration("HubCurrencies", "currencies", "Currency map", "Where each ISO 4217 currency is used"),
		new HubPageServiceDeclaration("HubRates", "fx", "Exchange rate board", "Daily ECB reference rates and their history"),
		new HubPageServiceDeclaration("HubLanguages", "languages", "Language map", "Where each ISO 639 language is official"),
		new HubPageServiceDeclaration("HubClassifications", "classifications", "Classification explorer",
			"NAICS, GICS, ICD-10-CM and internal hierarchies"),
		new HubPageServiceDeclaration("HubSubstances", "substances", "Substances & products explorer",
			"Substances with their structure, drug products with packages and GS1 barcodes"),
		new HubPageServiceDeclaration("HubCrosswalk", "crosswalk", "Reference Data Crosswalk",
			"Application code lists mapped to the enterprise reference lists: coverage, review, resolve, lineage"),
		new HubPageServiceDeclaration("Seed", "setup", "Seed reference data",
			"Installs the connector configuration, the asset drives and the refresh workflow, then loads the reference data you select"));

	private final String name;
	private final String hash;
	private final String label;
	private final String description;

	private HubPageServiceDeclaration(final String pName, final String pHash, final String pLabel, final String pDescription)
	{
		this.name = pName;
		this.hash = pHash;
		this.label = pLabel;
		this.description = pDescription;
	}

	public static List<HubPageServiceDeclaration> all()
	{
		return HubPageServiceDeclaration.ALL;
	}

	@Override
	public ServiceKey getServiceKey()
	{
		return ServiceKey.forModuleServiceName(RefDataPaths.MODULE, this.name);
	}

	@Override
	public UserService<DatasetEntitySelection> createUserService()
	{
		return new HubPageUserService(this.hash, this.label);
	}

	@Override
	public void defineActivation(final ActivationContextOnDataset pContext)
	{
		// offered on a Reference Data Hub only: a dataset whose model has the ReferenceSource table
		pContext.setActivationRule(pRule -> {
			final Adaptation dataset = pRule.getDataset();
			return dataset != null && dataset.getSchemaNode().getNode(Path.parse(RefDataPaths.SOURCE_TABLE)) != null;
		});
	}

	@Override
	public void defineProperties(final UserServicePropertiesDefinitionContext pContext)
	{
		pContext.setGroup(RefDataModuleRegistration.SERVICE_GROUP);
		pContext.setLabel(UserMessage.createInfo(this.label));
		pContext.setDescription(UserMessage.createInfo(this.description));
	}

	@Override
	public void declareWebComponent(final WebComponentDeclarationContext pContext)
	{
		pContext.setAvailableAsPerspectiveAction(true);
		pContext.setAvailableAsToolbarAction(true);
	}
}
