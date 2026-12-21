# Release notes

## 1.7.0 — 2026-12-18

### Onboarding reference data you subscribe to
- A registration names where the values come from: a hub table, a **subscription** (a provider's list loaded by a
  connector accelerator feed, with its licence: Allowed, Entitled applications, Internal; renewal date, cost owner,
  refresh cadence), a **linked** table of another dataset (your own module's list, indexed here), or typed values.
- A subscription is submitted only when a dry run of its feed shows 0 errors (`POST /v1/registrations/simulate`, MCP
  `refdata_simulate_feed`); after approval the feed becomes a hub source `SUB_<domain>`, runs once and the values are
  indexed; every refresh indexes them again and retires what the provider dropped. The provider's key stays in the
  connector.
- The licence is enforced: distribute and publish refuse an application the licence does not cover.

### Linked Local lists and wide lists without a developer
- A Local list kept in its own module's dataset is registered as Linked: the hub indexes code, label and synonyms (read
  with the caller's permissions) for matching, resolve, translate and lineage; the record stays where it is.
- Wide lists live in a table of their own (built in the Data Model Assistant) and answer `resolve` with their attributes.

### Alternative hierarchies: planned for 1.8
- Alternative hierarchies come in 1.8 as **inherited hierarchy views**: an inherited dataset of the hub where stewards
  change parents only, created by a workflow, published as a perspective sub-menu, read by consumers through a `view`
  parameter. The provider's hierarchy is never changed. Each value's *Parent* stays the hierarchy of 1.7.

### Generated codes and data quality dictionaries
- A code pattern on a domain (e.g. `SEG-{0000}`) generates the code of a new value (`POST …/values`, MCP
  `crosswalk_add_value`).
- Publish to the catalog makes each reference domain a data quality rule template of the catalog (allowed values: its
  active codes), applied automatically to every column that carries the domain's glossary term.

### Usage statistics, with Insight
- Every REST, MCP and hub page call is counted in its own dataset (`RefDataUsage / RefHubUsage`): who, application,
  channel, operation, reference data, status, time. Hub page › *Usage*, `GET /v1/usage`, MCP `refdata_usage`.
- With the Insight add-on: the function *[RefHub] Calls*, and Setup › 6 installs the indicators and the dashboard
  *Reference Data Hub usage* (`POST /v1/setup/insight/install`, administrators). Insight accepts its configuration only
  from server code, so the module writes it in one XML import with all privileges, only for its own fixed ids
  (`7ef10000-0e1d-4c0a-9a01-…`), never deleting anything, then computes the indicators once with the caller's session. The catalog's popularity (*Queries (30 days)*) of each hub table comes from the same counts.

### Fixed during verification on a running EBX
- ICD-10-CM in Classifications (about 77,000 codes) no longer loads every record into the page: the server keeps the
  tree (`GET /v1/tree/{table}`, cached five minutes per user) and the sunburst loads one node with its two rings, the
  next ones when a ring is opened; search runs on the server. Opening the view takes about 0.4 s on our 8100 instance
  (a 41,000-code chapter about 0.7 s). Switching classification systems while one is loading no longer draws the wrong one.
- A subscription's first load after approval was refused by the master lock: it now runs as the module's work on the
  steward's decision (the flag follows the connector bridge's worker thread).
- With a code pattern, initial values given as a label alone get generated codes (`CH-001`…); `code|label` lines keep
  their code.
- A value added by API gets the next order; a linked table may be written with or without `/root/`; registrations echo their source and licence fields.

### API and tests
- REST: usage, Insight install and run, registration simulate, values, classification tree (OpenAPI 51 paths). MCP: 31 tools.
- Offline tests: code patterns, generated initial values, usage operation and target naming (245 tests).

## 1.6.0 — 2026-12-17

### Registering new reference data: Global, Hybrid, Local
- A governed workflow, `RefDataRegistration`, registers a new reference list for people and AI agents alike: submit
  from the hub page (Crosswalk › *Register reference data*), `POST /v1/registrations` or the MCP tool
  `refdata_register_domain`; a steward other than the requester approves or rejects in the inbox, the hub page,
  `POST /v1/registrations/{id}/decision` or the MCP tool `refdata_decide_registration` (same work item, the steward's own
  session, four eyes, a reason for every rejection).
- Scopes on reference domains (Global: the publisher's list only; Hybrid: a global list plus local values; Local: your
  own list) and an origin on every value (Global or Local), enforced by the crosswalk trigger on every channel.
- New table *Crosswalk: registrations* (`XwRegistration`): the audit trail of who asked, through which channel, who
  decided and why; written by the module only. Two menu items: *Registrations waiting for a steward*, *Registrations*.

### The hub in the Data Catalog
- `POST /v1/catalog/sync` (stewards; Setup › 5): every reference table becomes a catalog asset with its columns,
  data quality rules (code formats of the standards, lifecycle consistency) and a pipeline gate (WARN, minimum 95); every
  reference domain an approved glossary term `RD_<domain>`, linked from the domain. Registration links new domains.
- `GET /v1/catalog/gate/{table}`: the gate verdict and its reasons, with the catalog's checks.

### Distributing reference lists anywhere
- `POST /v1/crosswalk/domains/{domain}/distribute` and MCP `crosswalk_distribute`: a reference list, with labels,
  synonyms, origin and attributes, sent to any write operation of any connector; `GET …/list` shows the document.
  The quality gate is checked before any list leaves the hub (distribute and publish): BLOCK refuses.

### Verified on a 6.3 server (17 Dec 2026)
- A steward's registration over MCP approved by an administrator (Local, 4 values, glossary term created); an
  administrator's Hybrid registration over MCP approved by a steward (250 global + 2 local values); self-approval
  refused; withdrawal recorded; direct edits of the registrations table refused.

### API and tests
- REST: registrations, catalog and distribution endpoints (OpenAPI 45 paths). MCP: 28 tools.
- Offline tests: registration parsing and checks, catalog term codes; the gate checks both governance workflows.

## 1.5.2 — 2026-12-10

### Perspective: colour icons
- Every group and item of the Reference Data Hub menu shows a colour icon: 63 flat 16x16 SVGs in the style and
  palette of the Data Catalog accelerator's menu, served by this module (`/ebx-reference-data/www/refhub/icons/`), so
  no other module is needed. `tools/menu_icons.py` writes them; section headers keep a FontAwesome class.
- The offline tests check that every group and item points to an icon file that exists.
- To get it on a server installed earlier: `POST /ebx-reference-data/rest/v1/setup/perspective` (administrators;
  manual menu changes are lost).

## 1.5.1 — 2026-12-10

### Perspective
- Every group and item of the Reference Data Hub menu has an icon (one FontAwesome style); the Atlas icon ships in the
  module (`/ebx-reference-data/www/refhub/atlas.svg`), so the tile has its icon on any server.
- The packaged menu matches the hub: a Barcodes (GS1) section; NAICS 2022, 2017, 2012, 2007 and 2002 groups with their
  sectors to national industries, and the 2002 → 2022 and 2007 → 2012 cross-references; *Value labels (languages)* in
  the Crosswalk; Setup with Hub configuration. Items whose dataset is not on the server are left out.
- `POST /v1/setup/perspective` (administrators) rebuilds the perspective from the release. An existing perspective is
  still never changed at startup.
- The offline tests check that every packaged menu item has an icon.

### Documentation
- User guide › *Installation: what gets created*: what the first start creates, what each Setup step adds, what stays
  with you; *Rebuilding the menu*. The Crosswalk and NAICS 2002–2022 are in the user guide.

## 1.5.0 — 2026-12-10

### New: the crosswalk in several languages
- **Value labels** (`XwValueLabel`): a reference value's label in every other language (French and English at least),
  with a description and synonyms. Domains list the languages they require (`languages`, e.g. `en,fr`); the overview
  counts the values still missing a label, and the Crosswalk tab shows it per domain.
- Answers in the caller's language: `lang` on resolve, translate, values, queue, export and lineage, and on the MCP
  tools `crosswalk_resolve` and `crosswalk_translate`; `fr-CA` falls back to `fr`, then to the main label. Every answer
  also carries all the labels.
- Matching uses the labels and synonyms of every language ("Allemagne" finds DE).
- Demo: French labels for every domain; Contoso Billing is a French-language application.

### New: built for 8,000 domains
- The overview is paged and filtered (`category`, `q`, `offset`, `limit`) and counts with SQL aggregates; the review
  queue is sorted by EBX. The Crosswalk tab gets category chips (a list beyond nine), a search box, paging and a
  language selector. Measured with 8,000 domains and 144,000 values: see docs/CROSSWALK.md › Scale.
- One steward group by default; a category may name its own steward role (`stewardRole`) for later.

## 1.4.1 — 2026-12-09

### Fix: models that point to the hub compile again
- Every primary key of the hub now has a maximum length. EBX cannot store a foreign key to an unlimited-length string,
  so a data model with a foreign key to a hub table (for example Higher Ed People 360, which points to countries,
  subdivisions, currencies and languages) failed to compile, with "Unlimited-length strings are not supported" in the
  kernel log, each time the hub model was rebuilt or republished.
- Lengths: country alpha-2 2, subdivision 16, currency 8, language 8, continent 2, ICD-10-CM 8, legal form 8,
  registration authority 16, GS1 AI 4, GS1 prefix 12, product NDC 12, package NDC 16, crosswalk domain ids 64, reference
  codes 128, application codes 200, configuration ids 128; see `KEY_LENGTHS` in `tools/governance_xsd.py`.
- `tools/governance_xsd.py` writes them (it runs after every model generator) and `--check` (run by `tools/test_local.sh`)
  refuses a primary key without a length, so a new table cannot bring the problem back.

## 1.4.0 — 2026-12-09

### New: the Reference Data Crosswalk
- Application code lists mapped to the enterprise reference lists: categories, reference and application domains,
  reference values (language, golden flag, hierarchy, synonyms), response attributes, application values with their
  status, proposal, confidence and approval. Six tables in the hub dataset, governed like the rest of the hub. See
  docs/CROSSWALK.md.
- Hub-backed reference domains: countries and currencies are synchronised from the hub's ISO tables, never typed twice.
- Applications are connectors of the connector accelerator: an inbound mapping loads their codes; an outbound write
  operation receives the approved crosswalk.
- Matching proposes a value for every new code (approved elsewhere, exact code in any code form, exact or native name,
  close spelling, abbreviation) with a confidence; above the domain's threshold it maps at once, sensitive domains are
  always reviewed.
- Review in the hub page's new **Crosswalk** tab (coverage, queue, resolve and translate, lineage) or through a change
  request (new action `review`).
- REST `/v1/crosswalk/...` (resolve, translate, lineage, export, publish, load, propose, decide, sync, queue) and six MCP
  tools (`crosswalk_*`).
- Setup › 4 installs a demo: four fictional applications and five reference domains.
- Perspective: section Reference Data Crosswalk (new installations; an existing perspective is never modified).

### New: NAICS editions
- `POST /v1/setup/naics-editions` (administrators) adds the NAICS 2017 and 2022 datasets next to 2002–2012 and the
  five-edition crosswalk `NAICS_Crosswalk_2002_2022` (model packaged as `NAICSCrosswalk5.xsd`).
- The NAICS changes view compares any two editions from 2002 to 2022 (default 2017 → 2022); the 2007 → 2012 crosswalk
  still works on its own.
- Default classification systems NAICS 2017 and NAICS 2022.

### Changes
- The change request workflow accepts action `review` (a filtered table in the child dataspace).
- The governance trigger can be extended (the crosswalk trigger inherits the master lock, lifecycle checks and delete
  guard).

## 1.3.0 — 2026-12-08

### New: the hub page is configured in EBX
- Five configuration tables in the hub dataset decide what the page shows: **domains** (label, colour, order),
  **views** (which tabs, their names and order), **map layers** (count per country of any hub table), and
  **classification systems** with their **levels**. Edit a record and reload: no code, no redeploy. See
  docs/CONFIGURATION.md.
- Classification systems in three shapes: one table per level, one table with a parent column, or a built-in view
  (ICD-10-CM, NUCC, NAICS changes). A classification kept in another dataset is shown where it is.
- A system whose dataset is not on the server is listed as *not installed* instead of failing.
- New default system *Geography* (continent › country › subdivision), built on the hub's own tables.
- Each source has a **Domain** field.
- Setup › Hub configuration: where the page's configuration comes from, links to the five tables, and *Add missing
  defaults*.
- Perspective: Setup › Hub configuration (new installations; an existing perspective is never modified).

### Changes
- Setup never overwrites what an administrator changed: missing configuration records and sources are added, existing
  ones keep their values (a source only gets its feed id refreshed, and a domain when it has none).
- The API's table list leaves out the configuration tables.
- `tools/export_config.py` exports the configuration to `seed/config.json`; `tools/config_xsd.py` adds the
  configuration tables to an exported model.

## 1.2.2 — 2026-12-07

- Install in a development workspace without a fixed folder layout: `tools/install.sh workspace` finds the server folder
  (the one with `lib/` and `conf/`) in `EBX_WORKSPACE`, or takes it from `EBX_SERVER_DIR`; a server kept outside the
  workspace gets a Tomcat context with the module's absolute path. `build.sh` and `tools/test_local.sh` find the server
  `lib/` the same way (or take `EBX_LIB_DIR`).
- Setup: the digital-asset drives point at `refhub-assets/<drive>` under the server working folder, and Setup no longer
  changes a drive that already exists (its stored images stay where they are).
- Change request page: the table's label as the title, readable field names and dates, and no Java object text.
- Documentation: install instructions for a standard EBX server and for a development workspace.

## 1.2.1 — 2026-12-06

- Four eyes: the requester of a change cannot approve it (`ebx.refdata.fourEyes`).
- Lifecycle checks on every channel: end of validity after its start; a successor that exists and is not retired.
- Expiry: `POST /v1/governance/expire` (stewards, dry run by default) retires the records whose end of validity has
  passed; call it daily from a scheduler.
- The `ds` parameter accepts any dataspace name EBX allows (hyphens and dots, as in a change request's draft).
- Fix: `module.xml` declares only workflow script beans; EBX refuses to start a module that declares other beans.

## 1.2.0 — 2026-12-04

### New: governance
- **Change requests on every reference table**: *Request a new record* on the table toolbar; *Request a change*,
  *Retire*, *Request deletion* and *Where used* on the record form (row icons too). Each change runs in a private child
  dataspace, is validated, and is approved by the `ReferenceDataSteward` role in EBX's compare view before it is merged
  into the master (workflow `RefDataChangeRequest`). See docs/GOVERNANCE.md.
- **Impact before any change**: the change request page lists every record that refers to the one being changed, in
  every dataset and dataspace, with a link to each referring table.
- **No delete of a record still in use**: refused on the page, by the workflow, and by a table trigger, so the Data
  Services API, imports and scripts obey it too. Retirement is offered instead.
- **Lifecycle on every record** (`lifecycle`: status Active/Retired, validFrom, validTo, replacedBy, changeNote).
  `lookup` and `validate` answer `status`, `active` and, for a retired code, `replacedBy` and `validTo`; `validate`
  answers `valid:false` for a retired code.
- **Master lock** (`ebx.refdata.governance=enforced`, default): only stewards, administrators, refresh jobs and approved
  merges write to `ReferenceData`.
- API: `GET /v1/whereused/{table}/{key}`, `POST /v1/changes`, `GET /v1/governance`, `POST /v1/governance/setup`.
  MCP: `refdata_where_used`, `refdata_request_change`, `refdata_governance` (16 tools).
- Setup › Install configuration creates the steward role and publishes the change request workflow.

### Changed
- `tools/export_config.py` re-applies the governance layer (`tools/governance_xsd.py`) after a Data Model Assistant
  export; `tools/test_local.sh` fails when the model lost it, checks the change page and the workflow's variables.
- `GET /v1/status` reports the data model the dataset uses.

## 1.1.0 — 2026-12-04

### New
- **REST API** under `/ebx-reference-data/rest/v1` (OpenAPI 3 description at `/v1/openapi.json`): sources and their
  freshness, refresh jobs, tables and records with keyset paging and search, code lookup (country by alpha-2, alpha-3 or
  numeric; currency; language; ICD-10-CM; UCUM; substance; package by NDC, GTIN or UPC; GS1 AI…), validation with check
  digits (GTIN, LEI, NDC, ISO shapes), ICD-10-CM hierarchy, currency conversion on ECB rates, GS1 element-string parsing.
  Every call runs with the caller's EBX permissions, down to the record and the field.
- **MCP server** at `/ebx-reference-data/rest/mcp` (protocol 2025-06-18, 13 tools): an AI agent can look up, validate,
  search and convert, and refresh a source. A refresh is a dry run unless the call says `dryRun:false` and `confirm:true`.
- **Background refresh jobs**: `POST /v1/sources/{id}/refresh` runs a source's feed (single call, NLM paged, one call per key)
  through the connector accelerator's in-JVM bridge with the caller's own session (no password, works under SSO).
- `tools/install.sh` (war into a standard EBX, or a development workspace), `tools/smoke.sh` (post-install check),
  `tools/bench.py` (load benchmark), `tools/test_local.sh` (offline gate, also run by CI on every push).

### Changed
- Repository layout of the other ON EBX accelerators: the module in `ebx-reference-data/`, `tools/` at the root, version
  from git tags (`tools/version.sh`), a release built only from a clean commit after the offline gate (`tools/package.sh`).
- The module reports its version, commit, build time and installation state at `GET /rest/v1/status`.

### Security (review and penetration test of this release, see SECURITY.md)
- Hub page: every value from the data and from the URL is escaped before it reaches the markup; `ds` and `dataset`
  URL parameters accept EBX identifiers only; a Content-Security-Policy forbids eval and foreign hosts; the barcode
  library loads without `new Function`.
- API: CSRF guard on state-changing calls (same-origin, `X-Requested-With`, or `Authorization` without a foreign origin);
  `nosniff`, `no-store`, `DENY` framing and `default-src 'none'` on every answer; XPath literals never built from a value
  holding both quote kinds; bounded inputs (search 100 chars, page 200 records, MCP body 256 KB, batch 20, JSON depth 64);
  no stack trace in an answer.

### Fixed
- 1.0.1 (not released separately): the module needs no Jackson; Apache-2.0 licence files.


## 1.0.1 — 2026-12-03 (tagged, not released: included in 1.1.0)

- Fix: the module no longer needs Jackson. 1.0.0 read its perspective definition with Jackson, which a standard EBX
  `lib/` does not have (only some development workspaces add it): on such a server the module failed at startup. The file is
  now read by a small built-in reader (`MiniJson`), and the war carries no Java library.
- Licence: Apache License 2.0 (`LICENSE`, `NOTICE`), and `THIRD-PARTY-NOTICES.md` for the JavaScript libraries and map data
  of the hub page.

## 1.0.0 — 2026-12-03

First packaged release of the Reference Data Hub, until now built by hand on a development workspace.

- Module `ebx-reference-data` with its own data model, dataset services for every hub view and a Seed service.
- Startup installers: ReferenceData dataspace, ReferenceDataHub dataset and the Reference Data Hub perspective,
  each created only when absent.
- Setup (Seed reference data): installs the connector configuration by label, the data sources, the digital-asset
  drives, the refresh workflow (through MCP), loads the static reference data, and seeds the selected domains in
  dependency order with a dry run first.
- Hub page: feeds resolved from the data sources instead of fixed ids; dataspace and dataset passed by the service;
  substances and products explorer; GS1 identifiers derived for packages.
- `tools/export_config.py` exports a live hub into the source tree.
