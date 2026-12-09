# User guide

## For data stewards: the hub

Open the **Reference Data Hub** perspective (or the dataset's Actions menu in `ReferenceData` › `ReferenceDataHub`).

| View | What you do there |
|---|---|
| Hub home | every source with its publisher, licence, cadence, record count and freshness; **Refresh now** and **Simulate** per source |
| World map | countries by continent, currency, language or any metric; click a country for its subdivisions, currencies and languages |
| Currencies, Exchange rates | ISO 4217 currencies and where they are used; ECB reference rates with history and a converter |
| Languages | ISO 639-1 by country, native names, script direction |
| Classifications | one explorer for every configured classification: geography, ICD-10-CM, GICS, NAICS and its 2007 → 2012 changes, GS1 GPC, NUCC, therapeutic areas, and your own |
| Substances & products | PubChem substances with structures, FDA products, ingredients and packages with their GTIN, UPC-A and DataMatrix |
| Setup | first installation on a server: configuration, static data, seeding (below) |

Every record opens in EBX (the drawer on the right), where the usual governance applies: history, permissions, workflow.

The tabs, domains, map layers and classification systems are configured in EBX (Setup › Hub configuration), so your
page may differ from this list. See [CONFIGURATION.md](CONFIGURATION.md).

### Changing reference data (change requests)

Every reference table has **Request a new record** at the top of the table, and every record has **Request a change**,
**Retire**, **Request deletion** and **Where used** at the top of its form (pencil and link icons on each row too).
Each opens a page with the record and every record that refers to it, anywhere in EBX. Give a reason and send:
EBX opens the change in your own draft dataspace, checks it, and a reference data steward approves it before it reaches
the master. A record that is still used cannot be deleted: retire it instead (it stays valid for the data that uses
it, and you can name its replacement). Details: [GOVERNANCE.md](GOVERNANCE.md).

### First installation (Setup)

1. **Install configuration**: connectors and feeds of the connector accelerator (matched by label; their secrets are never
   read or written), the data sources, the asset drives, the refresh workflow, the steward role and the change request
   workflow. Then add the approvers to the role `ReferenceDataSteward`.
2. **Load the static reference data**: ICD-10-CM chapters and categories, GS1 prefixes and symbologies.
3. **Choose the reference data to seed**: tick the domains, **Simulate selected** (nothing is written), then **Seed selected**.
4. Optional: **Derive GS1 identifiers** for the packages.

### Keeping it fresh

**Refresh now** on a source tile runs its feed; **Simulate** shows what would change. Schedule the workflow
*[Reference Data Hub] Refresh from open sources*, or ask your administrator to schedule the API (OPERATIONS.md).

## For integrators: the REST API

Base URL `https://<ebx>/ebx-reference-data/rest`, authenticated like any EBX REST call (Basic, bearer token or session).
The full contract is `GET /v1/openapi.json`. Answers are JSON; errors are `{"error": "...", "status": n}`.

```
# resolve a code: alpha-2, alpha-3 or numeric
GET /v1/lookup/country/FRA          -> {"found":true,"matchedField":"alpha3","record":{"_key":"FR",...}}
GET /v1/lookup/package/0074-4341-19 -> the package by NDC (also by GTIN-14 or UPC-A)

# validate before you store
GET /v1/validate/gtin?value=00300744341194   -> {"wellFormed":true,"known":true,...}
GET /v1/validate/lei?value=5493001KJTIIGC8Y1R12

# search and page (keyset: pass "next" as "after")
GET /v1/tables/Icd10Cm/records?q=diabetes&limit=50
GET /v1/tables/Icd10Cm/records?q=diabetes&limit=50&after=E08.65

# hierarchy, conversion, GS1
GET /v1/hierarchy/Icd10Cm/E11.9
GET /v1/fx/convert?from=USD&to=JPY&amount=100&date=2026-06-15
GET /v1/gs1/parse?data=(01)00300744341194(17)281231(10)LOT1

# refresh a source (needs write access; from a browser add X-Requested-With)
POST /v1/sources/CURRENCIES/refresh?dryRun=true   -> 202 {"jobId":"...","status":"QUEUED"}
GET  /v1/jobs/{jobId}                              -> {"status":"OK","counts":{"count":200,"updated":3,...}}
```

Lookup types: country, subdivision, continent, currency, language, legalform, registrationauthority, icd10, ucum,
dosageform, route, substance, product, package, gtin, gs1ai. Validation types: country, subdivision, currency, language,
icd10, ucum, gtin, lei, ndc, legalform.

## For AI agents: the MCP server

Endpoint `https://<ebx>/ebx-reference-data/rest/mcp` (streamable HTTP, JSON answers, protocol 2025-06-18), with the same
authentication as the API. Example with Claude Code:

```
claude mcp add --transport http ebx-refdata https://ebx.example.com/ebx-reference-data/rest/mcp \
  --header "Authorization: Bearer <token>"
```

Tools (16): `refdata_status`, `refdata_list_sources`, `refdata_get_source`, `refdata_refresh_source`, `refdata_get_job`,
`refdata_list_tables`, `refdata_search`, `refdata_get_record`, `refdata_lookup`, `refdata_validate`, `refdata_hierarchy`,
`refdata_fx_convert`, `refdata_gs1_parse`, `refdata_where_used`, `refdata_request_change`, `refdata_governance`. Every tool runs with the account's EBX permissions. `refdata_refresh_source`
is a dry run unless called with `dryRun: false` **and** `confirm: true`; give agents an account without write access to
`ReferenceData` if they should never refresh.
