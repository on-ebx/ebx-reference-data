# User guide

## For data stewards: the hub

Open the **Reference Data Hub** perspective (or the dataset's Actions menu in `ReferenceData` › `ReferenceDataHub`).

| View | What you do there |
|---|---|
| Hub home | every source with its publisher, licence, cadence, record count and freshness; **Refresh now** and **Simulate** per source |
| World map | countries by continent, currency, language or any metric; click a country for its subdivisions, currencies and languages |
| Currencies, Exchange rates | ISO 4217 currencies and where they are used; ECB reference rates with history and a converter |
| Languages | ISO 639-1 by country, native names, script direction |
| Classifications | one explorer for every configured classification: geography, ICD-10-CM, GICS, NAICS 2002 to 2022 and the changes between any two editions, GS1 GPC, NUCC, therapeutic areas, and your own |
| Substances & products | PubChem substances with structures, FDA products, ingredients and packages with their GTIN, UPC-A and DataMatrix |
| Crosswalk | each application's code lists mapped to the reference values, in several languages: coverage, the review queue, resolve and translate, lineage (below) |
| Setup | first installation on a server: configuration, static data, seeding, the crosswalk demo (below) |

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

## For data stewards: the Reference Data Crosswalk

The Crosswalk tab of the hub maps each application's codes (USA, U.S.A., C001, "États-Unis d'Amérique") to one governed
reference value (US · United States), in every language your domains require. Full reference: [CROSSWALK.md](CROSSWALK.md).

### The board

![The Crosswalk board: category chips, search, paging, language selector, and the totals](img/crosswalk/board.jpg)

- **Category chips** filter the domains (a list replaces the chips beyond nine categories); the search box finds a domain
  by id, name or standard; ‹ › page through them, 20 at a time.
- **The totals**: reference domains, applications and their lists, application codes, the share mapped, and the codes
  waiting for a steward.
- **Coverage by reference domain**: each application's list as a bar (green mapped, orange proposed, grey unmapped,
  red rejected). *Load* runs the application's inbound mapping, *Review* filters the queue, *⇡* sends the mapped codes
  back through its outbound operation. A badge counts the values still missing a label in a required language; click it
  to open them in EBX.
- **Language selector**: *Main labels*, *English*, *Français* (the languages your domains declare). Labels everywhere on
  the tab follow it.

### Matching

![Contoso Billing's codes in EBX, each mapped to a reference country, including the typo Itlaie](img/crosswalk/matching.jpg)

When an application's codes arrive, EBX proposes a reference value for each one and records how:

| Method | Confidence |
|---|---|
| Exact code | 100 |
| Approved by a steward for another application | 99 |
| Another code form (alpha-3, numeric, a code-like synonym) | 98 |
| The name, or a synonym, in any language | 97 |
| All the words of a name | 85 |
| A close spelling (typos) | up to 90 |
| An abbreviation | 70 to 85 |

A match tied between two values is never approved automatically. Each application domain sets *Approve automatically
at* (a confidence); a domain marked **sensitive** (gender, marital status) never approves automatically.

### Reviewing proposals

![The review queue with its Approve, Map and reject buttons](img/crosswalk/queue.jpg)

The queue lists the proposals, then the codes with no match, by confidence. **Approve** accepts the proposal, **Map**
takes the value chosen in the list, **✕** rejects the code. *Request a review (change request)* sends the codes of the
selected application to a draft dataspace for approval in EBX's compare view. In the governed master dataspace only
stewards (role `ReferenceDataSteward`, or the role a category names) and administrators decide.

![The same queue with French labels](img/crosswalk/queue-fr.jpg)

### Labels in several languages

Each reference value has a main label and, per language its domain lists (`languages`, e.g. `en,fr`), a **value label**
with a description and synonyms (Crosswalk › *Value labels (languages)* in the menu). Matching uses every language, so a
French application's "Allemagne" finds Germany. Answers come in the caller's language; `fr-CA` falls back to `fr`, then
to the main label.

### Resolve, translate and lineage

![Resolve: Fabrikam HR's FRAN is France](img/crosswalk/resolve.jpg)

Type a domain and a code, then **Resolve**: the reference value, how it was matched and approved, and its attributes.
Add a target domain to **translate** between applications:

![Translate: Northwind CRM's USA is Tailspin ERP's US](img/crosswalk/translate.jpg)

**Lineage** shows where a reference value comes from and every application code that stands for it, with the method and
who approved it:

![Lineage of United States](img/crosswalk/lineage.jpg)

The same answers come from the REST API (`/v1/crosswalk/resolve`, `/translate`, `/lineage`) and from the MCP tools
`crosswalk_resolve` and `crosswalk_translate`.

### Trying it

Setup › 4 · *Install the crosswalk demo*: categories, five reference domains with French labels, four fictional
applications (Northwind CRM, Tailspin ERP, Contoso Billing in French, Fabrikam HR) as sample-file connectors, their first
load and matching. Demo data only.

## Installation: what gets created

The module does not use EBX staging or an archive import. It creates what it needs in two stages.

**Automatically, the first time EBX starts with the module deployed** (from a release war, or from a build of the
GitHub repository); nothing to click:

| Created | Name | Notes |
|---|---|---|
| Dataspace | `ReferenceData` (child of Reference) | |
| Dataset | `ReferenceDataHub` | on the data model packaged in the module (`/WEB-INF/ebx/schemas/ReferenceDataHub.xsd`), so it does not appear in the Data Model Assistant |
| Perspective | **Reference Data Hub** | the full menu with a colour icon on every group and item (served by the module), and its Atlas icon |
| Services | hub page views, Seed, Request a new record / change / retirement / deletion, Where used | offered on the hub's tables |
| APIs | REST `/ebx-reference-data/rest/v1`, MCP server `/ebx-reference-data/rest/mcp` | |

What already exists is never changed: on a server that has the dataspace, the dataset or the perspective, they are
left as they are (see *Rebuilding the menu* below). `ebx.refdata.install=false` and `ebx.refdata.perspective=false`
turn this off (OPERATIONS.md).

**From Setup, by an administrator** (Reference Data Hub › Setup):

| Step | What it creates | Run again? |
|---|---|---|
| 1 · Install configuration | connectors and feeds in the connector accelerator, the data sources, the digital-asset drives, the refresh workflow (imported and published), the role `ReferenceDataSteward` and the change request workflow (published) | safe: existing items are matched by name and updated, secrets are never read or written |
| 2 · Load the static reference data | ICD-10-CM chapters and categories, GS1 prefixes and symbologies, a demo internal hierarchy | fills empty tables only, unless you tick *overwrite* |
| 3 · Seed | the reference data itself, read from the publishers (ISO, GLEIF, ECB, US Census, FDA, PubChem, GS1…); *Simulate* first writes nothing | refreshes |
| 4 · Crosswalk demo (optional) | categories, five reference domains with French labels, four fictional applications as connectors, their mappings, the first load and matching | keeps what you changed |
| Hub configuration › Add missing defaults | the packaged tabs, domains, map layers and classification systems | never changes a record you edited |

**What stays with you**

- Put the approvers in the role `ReferenceDataSteward` (EBX directory; with LDAP or SSO, create the role there).
- Write access is enforced by the module, not by EBX permission rules: with `ebx.refdata.governance=enforced` (the
  default) only stewards, administrators, the refresh jobs and approved change requests write to `ReferenceData`;
  everybody else goes through change requests (GOVERNANCE.md).
- Your own data models that point to hub tables (countries, currencies, languages…) are yours to publish.
- NAICS 2017 and 2022: when the server has the `NAICS` dataspace with `NAICS_2012`, an administrator calls
  `POST /ebx-reference-data/rest/v1/setup/naics-editions` to create the `NAICS_2017`, `NAICS_2022` and
  `NAICS_Crosswalk_2002_2022` datasets; they start empty: load the US Census Bureau files into them with an EBX import or the Data Services REST API
  (there is no Setup feed for them yet).
  Their menu groups appear once the datasets exist (after *Rebuilding the menu*).

**Requirements**: EBX 6.3 and the connector accelerator 1.1 or later in the same Tomcat (Setup and every refresh go
through it).

### Rebuilding the menu

The perspective is installed once and then left alone, so a server installed with an older release keeps its older
menu. An administrator rebuilds it from the current release with

```
POST /ebx-reference-data/rest/v1/setup/perspective
```

It deletes the Reference Data Hub perspective and installs the packaged one. Changes made to the menu by hand in EBX
are lost, and menu item numbers change (bookmarked item links stop working). Menu items for datasets that are not on
the server (NAICS editions, for example) are left out.

### First installation (Setup), step by step


1. **Install configuration**: connectors and feeds of the connector accelerator (matched by label; their secrets are never
   read or written), the data sources, the asset drives, the refresh workflow, the steward role and the change request
   workflow. Then add the approvers to the role `ReferenceDataSteward`.
2. **Load the static reference data**: ICD-10-CM chapters and categories, GS1 prefixes and symbologies.
3. **Choose the reference data to seed**: tick the domains, **Simulate selected** (nothing is written), then **Seed selected**.
4. Optional: **Derive GS1 identifiers** for the packages.
5. Optional: **Install the crosswalk demo** (Setup › 4).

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
