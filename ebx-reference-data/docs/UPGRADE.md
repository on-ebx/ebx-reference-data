# Upgrade

## From 1.7.0 to 1.7.1

1. Install the new war (or workspace folder) and **restart Tomcat**: the crosswalk trigger changed (a Hybrid domain may
   now take its values from a subscription feed), and a hot redeploy keeps the old trigger. The data model is unchanged;
   nothing to republish.
2. MCP now lists 32 tools (`refdata_taxonomy_sync`). Clients that check the count must expect 32.
3. Optional: Setup › 7 installs the fictional licensed-list demo; Setup › 8 publishes the reference lists as taxonomies
   when the Ontology module (`ebx-ontologies`) is installed. Set `ebx.refdata.taxonomy.dataspace` if its dataset is not
   in `AccelOntologies`.

## From 1.6.x to 1.7.0

1. Deploy the war and **restart Tomcat**. At start the module creates the usage dataspace `RefDataUsage` and dataset
   `RefHubUsage` (its own model, `RefHubUsage.xsd`) and, with the Insight add-on, registers the function *[RefHub] Calls*.
2. The hub model gains fields on `XwDomain` and `XwRegistration` (source, feed, licence, code pattern, last indexing). If the dataset uses a model published from the Data Model
   Assistant, re-import it from the module and publish it (`import_data_model_from_module`, then `publish_data_model`),
   checking first that the published model holds no table the module does not declare.
3. Optional: Setup › 6 installs the Insight usage dashboard; Setup › 5 publishes the catalog again (popularity and the
   data quality dictionaries).

MCP now lists 31 tools. Existing domains keep working: without a source they read as Hub when a hub table backs them,
Typed otherwise.

## From 1.5.x to 1.6.0

1. Deploy the war and **restart Tomcat** (the model gains `XwRegistration`, fields on `XwDomain` and
   `XwReferenceValue`, and the *Financial markets* tables `MarketIdentifier` (ISO 10383 MIC) and `CfiCode`
   (ISO 10962 CFI), until now added on the server by the Financial Services accelerator; a hot redeploy keeps stale
   triggers). If the dataset uses a data model published from the Data Model Assistant, re-import the model from the
   module and publish it (`import_data_model_from_module`, then `publish_data_model`); then republish the models that
   point to hub tables. **Check first** (`list_tables` on the dataset) that the published model holds no table the
   module does not declare: a re-import replaces the model with the module's.
2. Setup › *Install configuration* imports and publishes the new workflow `RefDataRegistration` (or import
   `seed/workflow-RefDataRegistration.json` by hand).
3. Optional: `POST /v1/setup/perspective` (administrators) for the two new *Registrations* menu items.
4. Optional, with the Data Catalog: Setup › 5 *Publish to the catalog*.

Existing domains keep working: without a scope they read as Hybrid when hub-backed, Local otherwise; set their scope
when convenient. MCP now lists 28 tools.

## From 1.5.x to 1.5.2

1. Replace the war and run `tools/smoke.sh`.
2. For the colour menu icons, as an administrator: `POST /ebx-reference-data/rest/v1/setup/perspective` (replaces the
   Reference Data Hub perspective; manual menu changes are lost, item numbers change).

No data or data model changes.

## From 1.5.0 to 1.5.1

1. Replace the war and run `tools/smoke.sh`.
2. To get the new menu (icons on every item, Barcodes (GS1), NAICS 2002–2022, Value labels), as an administrator:
   `POST /ebx-reference-data/rest/v1/setup/perspective`. It replaces the Reference Data Hub perspective: changes made
   to its menu by hand are lost and item numbers change. Skip it to keep your menu.

No data or data model changes.

## From 1.4.x to 1.5.0

1. Replace the war and run `tools/smoke.sh`.
2. If your dataset uses a data model published from the Data Model Assistant, re-import the model from the module and
   publish it; then republish the models that point to the hub (e.g. `UMassPeople360`).
3. Set the languages of your reference domains (`languages`, e.g. `en,fr`) and add the missing labels (Crosswalk tab ›
   the *missing* badge). Setup › 4 adds the demo's French labels.

## From 1.4.0 to 1.4.1

1. Replace the war and run `tools/smoke.sh`.
2. If your dataset uses a data model published from the Data Model Assistant, re-import the model from the module and
   publish it (`import_data_model_from_module`, then `publish_data_model`).
3. Republish every data model that has a foreign key to a hub table (e.g. `UMassPeople360`), so its datasets compile
   again. The kernel log no longer reports "Unlimited-length strings are not supported".

No data changes: every stored key is shorter than its new limit.

## From 1.3.x to 1.4.0

1. Back up, or snapshot the `ReferenceData` dataspace.
2. Replace the war (`tools/install.sh war <tomcat>/webapps`) and run `tools/smoke.sh`.
3. If your dataset uses a data model published from the Data Model Assistant, re-import the model from the module and
   publish it (`import_data_model_from_module`, then `publish_data_model`), so it gets the six crosswalk tables and the
   view `xw`. A dataset bound to the module's schema has them already.
4. Hub › Setup › Hub configuration › **Add missing defaults** adds the Crosswalk tab and the NAICS 2017 and 2022
   systems. To compare any two NAICS editions, set *Level names* of the system NAICS_CHANGES to two editions
   (e.g. `2017,2022`) and create the datasets with `POST /v1/setup/naics-editions`, then load their rows.
5. Optional: Setup › 4 installs the crosswalk demo.

Nothing existing changes: the crosswalk tables start empty.

## From 1.2.x to 1.3.0

1. Back up, or snapshot the `ReferenceData` dataspace.
2. Replace the war (`tools/install.sh war <tomcat>/webapps`) and run `tools/smoke.sh`.
3. If your dataset uses a data model published from the Data Model Assistant (`GET /rest/v1/status` → `dataModel`
   starts with `urn:ebx:publication:`), re-import the model from the module and publish it, so it gets the five hub
   configuration tables and the sources' Domain field: with the data model MCP tools, `import_data_model_from_module`
   then `publish_data_model`. A dataset bound to the module's schema has them already.
4. Open the hub › Setup › Hub configuration › **Add missing defaults** (or run Install configuration): it writes the
   default configuration and fills in the domain of every source, and changes nothing you edited.

Until step 4 the page runs on the packaged defaults and looks as in 1.2. Behaviour change: Install configuration no
longer resets an existing source; it only refreshes its feed id. See CONFIGURATION.md.

## From 1.1.x to 1.2.0

1. Back up, or snapshot the `ReferenceData` dataspace.
2. Replace the war (`tools/install.sh war <tomcat>/webapps`) and run `tools/smoke.sh`.
3. Open the hub › Setup › **Install configuration** as an administrator: it creates the role `ReferenceDataSteward` and
   publishes the workflow `RefDataChangeRequest`. Add the approvers to the role.
4. If your dataset uses a data model published from the Data Model Assistant (`GET /rest/v1/status` → `dataModel`
   starts with `urn:ebx:publication:`), re-import the model from the module and publish it, so it gets the lifecycle
   group, toolbars and triggers: with the data model MCP tools, `import_data_model_from_module` then `publish_data_model`.
   A dataset bound to the module's schema (`module:ebx-reference-data:…`) has them already.

Existing records have no lifecycle status: they count as Active. Behaviour changes: users who are neither stewards
nor administrators can no longer edit `ReferenceData` directly (set `ebx.refdata.governance=open` to keep the 1.1
behaviour), and a delete of a record still referred to is refused.

## From 1.0.x to 1.1.0

1. Back up, or snapshot the `ReferenceData` dataspace.
2. Replace the war: `tools/install.sh war <tomcat>/webapps` (the previous war is kept as `.bak-<date>`). Tomcat redeploys it.
3. Run `tools/smoke.sh` against the server.

Nothing in your data changes: 1.1.0 has the same data model, dataset and perspective. It adds the REST API and the MCP
server, and the hub page's security fixes.

Behaviour changes:
- The hub page accepts only EBX identifiers in its `ds` and `dataset` URL parameters (letters, digits, `_ . -`). A link with
  another value opens the default `ReferenceData` / `ReferenceDataHub`.

Development workspaces: the module moved one folder down (`ebx-reference-data/ebx-reference-data/`). Run
`tools/install.sh workspace` once: it updates the Tomcat context file (keeping the old one as `.bak`).

## General rules

- The module never changes an existing dataset or perspective at startup (rebuild the perspective with
  `POST /v1/setup/perspective`). When a release changes the data model, its
  release notes say so and the new model is published with the war (EBX applies it to the dataset; added fields start empty).
- Roll back by putting the previous war back (`.bak-<date>`) and restarting.
