# ebx-reference-data — Reference Data Hub for EBX

Public and industry reference data for EBX, loaded from the official sources through the connector accelerator
(`ebx-connectors`) and governed like any other EBX data:

| Domain | Content | Source |
|---|---|---|
| Geography | Continents, countries (ISO 3166-1 alpha-2/alpha-3/numeric), subdivisions (ISO 3166-2) | GLEIF, Wikidata, Countries GraphQL |
| Currencies & FX | Currencies (ISO 4217), daily reference rates vs EUR with history | ECB via Frankfurter |
| Languages | ISO 639-1 with native names and script direction | Countries GraphQL |
| Legal entities | Entity legal forms (ISO 20275), registration authorities | GLEIF |
| Industry classifications | NAICS, GICS and crosswalks (explorer) | — |
| Life sciences | ICD-10-CM (about 75k codes with their hierarchy), FDA dosage forms and routes, UCUM units, substances (PubChem), drug products, ingredients and packages (FDA NDC), a demo internal hierarchy | US National Library of Medicine, openFDA, PubChem |
| Barcodes (GS1) | GS1 Application Identifiers, symbologies, company prefixes; GTIN-14, UPC-A and DataMatrix for packages | GS1 |

The hub page (sources and freshness, world map, currency map, exchange-rate board, language map, classification
explorer, substances & products explorer) opens inside EBX as dataset services and from the packaged perspective.

## Requirements

- EBX 6.3 (built against 6.3; `--release 8` bytecode). No extra Java library: the war runs on a standard ON EBX `lib/`.
- **ebx-connectors** (connector accelerator) 1.1 or later: it runs every feed. Required.
- **ebx-addon-dama** (digital asset manager): optional, for structure and barcode images stored as assets.
- **ebx-assistant** with its MCP endpoints: optional, lets Setup import and publish the refresh workflow.
- Outbound HTTPS from the EBX server to the sources (GLEIF, frankfurter.app, query.wikidata.org,
  countries.trevorblades.com, clinicaltables.nlm.nih.gov, api.fda.gov, pubchem.ncbi.nlm.nih.gov, ref.gs1.org).

## Install a release

1. Download `ebx-reference-data-<version>-ebx<ebx>.zip` from the GitHub release and check it:
   `shasum -a 256 -c ebx-reference-data-<version>-ebx<ebx>.zip.sha256`.
2. Copy `ebx-reference-data.war` next to `ebx.war` (Tomcat `webapps/`), like any EBX add-on, and restart.
3. At startup the module creates, when they are absent: the **ReferenceData** dataspace, the **ReferenceDataHub**
   dataset on the packaged data model, and the **Reference Data Hub** perspective. Nothing that exists is modified.
4. Open the perspective → **Setup → Seed reference data** (also in the dataset's Actions menu):
   1. *Install configuration*: connectors and feeds (matched by label, secrets never touched), data sources,
      asset drives and components, refresh workflow (imported and published through MCP when available).
   2. *Load the static reference data*: ICD-10-CM chapters and categories, GS1 prefixes and symbologies, demo hierarchy.
   3. *Choose the reference data to seed*: tick domains, **Simulate selected** (dry run, nothing written), then
      **Seed selected**. Feeds run in dependency order; paged and one-call-per-key feeds are handled by the page.
   4. Optional: *Derive GS1 identifiers for packages*.
5. Afterwards each source tile on **Hub home** has its own Refresh / Simulate, and the workflow
   *[Reference Data Hub] Refresh from open sources* can be scheduled.

System properties: `-Debx.refdata.install=false` (no dataspace/dataset creation), `-Debx.refdata.perspective=false`.

## Develop

Layout (same conventions as the other accelerators of this workspace):

```
ebx-reference-data/
  build.sh                compile into target/classes with ../ebx-ps-fasttrack-server/lib (no Maven)
  package.sh              release: dist/*.war, dist/*-ebx<ver>.zip + .sha256
  pom.xml                 same build with Maven (EBX jars installed in your repository)
  VERSION, CHANGELOG.md
  tools/export_config.py  pulls the live configuration of a hub into the source tree (see below)
  tomcat/ebx-reference-data.xml   development context for Tomcat (conf/Catalina/localhost)
  src/main/java/com/on/ebx/refdata/
      RefDataModuleRegistration   services + startup installers
      RefDataInstaller            dataspace and dataset when absent
      PerspectiveInstaller        perspective when absent (resources/.../ReferenceDataHub.perspective.json)
      HubPageServiceDeclaration   one dataset service per hub view: Hub, HubMap, HubCurrencies, HubRates,
                                  HubLanguages, HubClassifications, HubSubstances, Seed
  src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd   the data model
  src/main/webapp/www/refhub/   the hub page (index.html, lib/, data/) and seed/ (configuration and static data)
```

Development deployment: copy `tomcat/ebx-reference-data.xml` to `ebx-ps-fasttrack-server/conf/Catalina/localhost/`,
run `./build.sh`, restart Tomcat. The page is served from `src/main/webapp`, the classes from `target/classes`.

### Changing the hub

The configuration lives in EBX while you work on it (data model in the Data Model Assistant, feeds in the
connector accelerator, workflow in the workflow modeler). When it is right, export it into the source tree and commit:

```
python3 tools/export_config.py            # EBX at http://localhost:8100, account admin/admin by default
EBX_URL=http://localhost:8080 EBX_USER=... EBX_PASSWORD=... python3 tools/export_config.py
git diff                                   # review: XSD, connectors.json, sources.json, tables/, workflow
./build.sh && ./package.sh 6.3
```

Feeds are referenced by **label** everywhere in `seed/` (mapping ids differ between servers): keep the
`RefHub:` prefix on their labels.

## Release on GitHub

1. Bump `VERSION`, `pom.xml` and `CHANGELOG.md`.
2. `./package.sh 6.3` (one zip per supported EBX version).
3. `gh release create v<version> dist/ebx-reference-data-<version>-ebx6.3.zip dist/ebx-reference-data-<version>-ebx6.3.zip.sha256 --notes-file CHANGELOG.md`

## Known limits (1.0.0)

- Digital-asset components are exported bound to the data model they were configured on. On a fresh install, open
  *Administration → Digital Asset Management → Digital asset components* and set the data model of the `RefHub*`
  components to this module's model, or the structure and barcode fields will not offer uploads. The hub page
  does not depend on them: it draws structures from PubChem and barcodes from the GS1 identifiers.
- ICD-10-CM and UCUM are paged by the hub page (the NLM API pages by offset); the scheduled workflow covers the
  ISO, GLEIF and ECB feeds. An offset pagination strategy in the connector accelerator would let one scheduled
  run cover them too.

## Licence

Apache License 2.0, see [LICENSE](LICENSE). Bundled JavaScript libraries and map data: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## Licences of the data

GLEIF (CC0), ECB data (free reuse; Frankfurter API MIT), Wikidata (CC0), Countries GraphQL (MIT),
NLM Clinical Tables, openFDA and PubChem (US government, public domain), GS1 reference files (GS1 terms of use).
ICD-10-CM is a US adaptation of the WHO ICD-10; check the terms for your use. Licensed vocabularies (MedDRA,
SNOMED CT, ATC) are not included.
