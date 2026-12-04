# EBX Reference Data Hub

Public and industry reference data for EBX, loaded from the official publishers through the connector accelerator and
governed like any other EBX data, with a REST API and an MCP server so applications and AI agents use the same codes.

| Domain | Content | Source |
|---|---|---|
| Geography | Continents, countries (ISO 3166-1 alpha-2/alpha-3/numeric), subdivisions (ISO 3166-2) | GLEIF, Wikidata, Countries GraphQL |
| Currencies & FX | Currencies (ISO 4217), daily reference rates vs EUR with history | ECB via Frankfurter |
| Languages | ISO 639-1 with native names and script direction | Countries GraphQL |
| Legal entities | Entity legal forms (ISO 20275), registration authorities | GLEIF |
| Industry classifications | NAICS, GICS and crosswalks (explorer) | — |
| Life sciences | ICD-10-CM (about 75k codes with their hierarchy), FDA dosage forms and routes, UCUM units, substances (PubChem), drug products, ingredients and packages (FDA NDC), a demo internal hierarchy | US National Library of Medicine, openFDA, PubChem |
| Barcodes (GS1) | GS1 Application Identifiers, symbologies, company prefixes; GTIN-14, UPC-A and DataMatrix for packages | GS1 |


- **Hub page** inside EBX: sources and freshness, world map, currencies and exchange rates, languages, ICD-10-CM and
  industry classification explorers, substances and products with their barcodes, guided Setup.
- **REST API** (`/ebx-reference-data/rest/v1`, OpenAPI 3): lookups by any code form, validation with check digits,
  search and keyset paging, hierarchies, currency conversion, GS1 parsing, refresh jobs.
- **MCP server** (`/ebx-reference-data/rest/mcp`, 13 tools) for AI agents; refreshes are dry runs unless confirmed.
- **Governed**: every read and refresh runs with the caller's EBX permissions; history, workflow and snapshots are EBX's.

## Requirements

- EBX 6.3, Java 8 or later. The war carries no Java library.
- The connector accelerator (`ebx-connectors`) 1.1 or later in the same server: it runs every feed.
- Optional: the digital asset manager add-on (structure and barcode images as assets), `ebx-assistant` MCP (Setup imports
  the refresh workflow through it).
- Outbound HTTPS from the server to the publishers: GLEIF, frankfurter.app, query.wikidata.org, countries.trevorblades.com,
  clinicaltables.nlm.nih.gov, api.fda.gov, pubchem.ncbi.nlm.nih.gov, ref.gs1.org.

## Install

1. Download `ebx-reference-data-<version>.zip` from the GitHub release; check it with
   `shasum -a 256 -c ebx-reference-data-<version>.zip.sha256`; unzip.
2. `tools/install.sh war <tomcat>/webapps` (or copy `ebx-reference-data.war` beside `ebx.war`).
3. `EBX_AUTH=user:password tools/smoke.sh https://<your-ebx>` checks the installation.
4. In EBX, open the **Reference Data Hub** perspective › **Setup** and follow its four steps.

Details: [OPERATIONS](ebx-reference-data/docs/OPERATIONS.md) · [USER GUIDE](ebx-reference-data/docs/USER-GUIDE.md) ·
[UPGRADE](ebx-reference-data/docs/UPGRADE.md) · [SECURITY](SECURITY.md) · [PERFORMANCE](ebx-reference-data/docs/PERFORMANCE.md) ·
[RELEASE NOTES](ebx-reference-data/docs/RELEASE-NOTES.md)

## Performance

1,500 requests/s at p95 8.4 ms on a workstation (mixed lookups, searches, pages, MCP calls); the 76,587 ICD-10-CM codes
read through the API in 2.6 s. Measure your server with `tools/bench.py`; see [PERFORMANCE](ebx-reference-data/docs/PERFORMANCE.md).

## Develop

The module is in [`ebx-reference-data/`](ebx-reference-data) (developer guide: [GUIDE.md](ebx-reference-data/GUIDE.md)),
the tooling in [`tools/`](tools): `test_local.sh` (offline gate, also run by CI), `package.sh` (release from a clean commit),
`install.sh`, `smoke.sh`, `bench.py`, `gen_openapi.py`, `export_config.py`, `version.sh` (version from git tags).

## Licence

Apache License 2.0, see [LICENSE](LICENSE) and [NOTICE](NOTICE). JavaScript libraries and map data of the hub page:
[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## Licences of the data

GLEIF (CC0), ECB data (free reuse; Frankfurter API MIT), Wikidata (CC0), Countries GraphQL (MIT),
NLM Clinical Tables, openFDA and PubChem (US government, public domain), GS1 reference files (GS1 terms of use).
ICD-10-CM is a US adaptation of the WHO ICD-10; check the terms for your use. Licensed vocabularies (MedDRA,
SNOMED CT, ATC) are not included.
