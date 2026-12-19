# Governance

From 1.2.0 the hub's master reference data changes only through an approved change request. Every reference table
(all of them except the data sources table) gets the same four actions, the same impact check and the same workflow.

## What a user sees

| Where | Button | What happens |
|---|---|---|
| Table view, top toolbar | **Request a new record** | Opens a change request to create a record |
| Table view, each row | pencil · link icons | Request a change · Where used |
| Record form, top toolbar | **Request a change**, **Retire**, **Request deletion**, **Where used** | Opens the change request page for that record |

The change request page shows the record (with its status) and **every record that refers to it**, in every dataset
and dataspace: table, field, count and an Open link per referring table. The requester gives a reason (at least five
characters) and sends the request.

- **Delete** is refused while anything refers to the record. The page lists the referring records and offers
  *Request retirement instead*. The same rule holds below the UI: a table trigger refuses the delete through the
  Data Services REST API, imports and scripts too (`Cannot delete Country FR: it is used by …`).
- **Retire** keeps the record and its references valid: it sets `lifecycle/status = Retired` and `lifecycle/validTo`
  to today. Fill `lifecycle/replacedBy` to name the successor. The lookup and validate APIs answer `active:false` and
  the successor for a retired code, and validate answers `valid:false` so new data stops using it.
- **Create** and **Edit** open the record in a private child dataspace (`RefDataCR-<process>`), so nobody sees the draft.

## The workflow (RefDataChangeRequest)

1. *Prepare* (script): creates the child dataspace, applies a retirement or a deletion there.
2. *Enter / make the change* (requester): EBX's own form, in the child dataspace.
3. *Validity check*: errors send the requester back to correct them; an untouched request ends without approval.
4. *Approve the change* (role `ReferenceDataSteward` or an administrator): EBX's compare view of the child against
   the master, filtered to the table. Reject needs a comment and returns the request. Four eyes: the requester cannot
   approve their own request, administrators included (`ebx.refdata.fourEyes=false` allows it on a one-person server).
5. *Publish*: merges the child into the master and closes it. A rejected or cancelled request closes the child; the
   master is untouched.

Every record gets a `lifecycle` group (status, validFrom, validTo, replacedBy, changeNote): the change note of the
merged request explains the change in the record's history.

## Lifecycle checks

A table trigger keeps every record's lifecycle consistent, on every channel: the end of validity is not before its
start, and `replacedBy` names another record of the same table that is not itself retired.

## Expiry

`POST /v1/governance/expire?dryRun=false` (stewards) marks Retired every Active record whose `validTo` has passed,
with a change note; without `dryRun=false` it only lists them. Run it daily from your scheduler (cron, the EBX Data
connector, a CI job) with a steward's account. `?ds=` targets another dataspace, such as a change request's draft.

## The master lock

With `ebx.refdata.governance=enforced` (the default), only stewards, administrators, the refresh jobs and the merge of
an approved request write to the master dataspaces (`ReferenceData` by default). Everybody else works through change
requests. `open` turns the lock off (the delete guard and the buttons stay).

| JVM property | Default | Meaning |
|---|---|---|
| `ebx.refdata.governance` | `enforced` | `enforced` or `open` |
| `ebx.refdata.governance.masterDataspaces` | `ReferenceData` | comma-separated dataspaces under the lock |
| `ebx.refdata.stewardRole` | `ReferenceDataSteward` | role that approves and may edit the master directly |
| `ebx.refdata.deleteGuard` | `true` | `false` lets an administrator run a bulk clean-up without the where-used check |
| `ebx.refdata.fourEyes` | `true` | `false` lets a requester approve their own change request |

## Registering new reference data (RefDataRegistration)

A new reference list is registered, never created by hand: the same governed workflow for a person (hub page, EBX inbox)
and for an AI agent (REST, MCP), with the same rules.

| Scope | What it is | Required | Values |
|---|---|---|---|
| **Global** | The list as an external authority publishes it (ISO, GS1, a regulator) | `publisher`, and `hubTable` + `hubCodeField` when the hub loads it | only from the publisher (origin Global); nobody types them in |
| **Hybrid** | A global list plus your organisation's own values (ISO countries plus internal territories) | `hubTable` + `hubCodeField` | global values synchronised from the hub table, plus your additions (origin Local) |
| **Local** | Your organisation's own list (customer segments, internal cost categories) | nothing more | entered with the request (`initialValues`) and kept by stewards |

The crosswalk trigger keeps the scopes true whatever the channel: a Local domain cannot name a hub table (only a table of
another dataset, when Linked), a Hybrid one must, a Global one accepts only values of origin Global (a value synchronised from a hub record always is). Domains
created before 1.6 have no scope: read as Hybrid when a hub table backs them (their hand-added values stay valid),
Local otherwise.

1. **Submit** (anyone who may read the hub): hub page › Crosswalk › *Register reference data*, `POST /v1/registrations`
   or the MCP tool `refdata_register_domain`. The proposal is checked (id free and not already waiting, scope rules,
   hub table and fields exist, category, languages, value codes) and recorded in **Crosswalk: registrations**
   (`XwRegistration`, status Submitted, with the requester and the channel: Hub page, REST API or MCP).
2. **Build the domain** (script): checks it again, then builds the domain, its initial values and, for Global or Hybrid,
   its global values synchronised from the hub table, in a dataspace of its own (`RefDataReg-<process>`).
3. **Approve the registration** (role `ReferenceDataSteward` or an administrator): EBX's comparison of that dataspace
   with the master. Four eyes: the requester cannot approve, administrators included; the requester may reject it to
   withdraw it. Rejecting needs a reason. Decided in the inbox, in the hub page, with
   `POST /v1/registrations/{id}/decision` or with the MCP tool `refdata_decide_registration`: the decision completes the
   same work item with the steward's own session, and who decided and why is recorded either way.
4. **Publish**: merges the domain into the master, marks the registration Registered and, when the Data Catalog is
   installed, creates the domain's approved glossary term `RD_<domain>` and links it from the domain. A rejection or a
   blocked request closes the dataspace; the master is untouched and the registration says why.

Give the role `ReferenceDataSteward` read-write on the hub dataset when the server restricts dataset access by profile
(on our 8100 server the role had none: stewards got "You may not read this dataset"). A synchronous launch makes EBX
start the approval step for the requester when the requester may take it (a steward); the module gives it back to the
steward queue right after the submission, and a steward who decides takes it over.

### Where the values come from (1.7)

Next to its scope, a registration says where the values come from (`source`):

| Source | Scopes | What you give | What happens |
|---|---|---|---|
| **Hub** | Global, Hybrid | `hubTable`, `hubCodeField` | the values are synchronised from a table the hub loads (ISO, GLEIF, GS1...) |
| **Subscription** | Global, Hybrid | `feed` (a connector accelerator feed, `RefHub:...`), `publisher` (the provider), `redistribution`, optionally `cadence`, `licenceTerms`, `entitledApplications`, `licenceRenewal`, `costOwner`, and a table of its own (`sourceDataset`, `hubTable`, `hubCodeField`) for wide records | the request is submitted only when a dry run of the feed shows 0 errors (`POST /v1/registrations/simulate`, MCP `refdata_simulate_feed`; the result is recorded with the request). After approval the feed becomes a hub source `SUB_<domain>` (Sources tab: freshness, Simulate, Refresh now), runs once, and the values are indexed; every refresh indexes them again and retires what the provider dropped |
| **Linked** | Local | `sourceDataset` (and `sourceDataspace` when not the hub's), `hubTable`, `hubCodeField` | the list stays in its own module's dataset; the hub keeps an index (code, label, synonyms) for matching, resolve, translate and lineage, read with the caller's permissions; Sync refreshes it |
| **Typed** | Local, Hybrid | `initialValues`, optionally `codePattern` | stewards keep the values; a code pattern (e.g. `SEG-{0000}`) gives the code of a value added without one |

The provider's key or password is entered in the connector accelerator by an administrator; the hub only names the feed.
The licence decides where the list may go: **Allowed** (any application), **Entitled** (only `entitledApplications`),
**Internal** (never sent to an application). Distribute and publish refuse the others with the licence's reason.

A wide list (many attributes per value) lives in a table of its own: build it with the Data Model Assistant (no code; or
ask an AI agent with EBX's data-model MCP tools), load it with a feed or by hand, and register it as Linked (your own
list) or Subscription (a provider's). Its attributes answer `resolve` through response attributes (`hubField`).

`XwRegistration` is the audit trail: only the module writes it (forms, imports and scripts are refused, stewards
included); an administrator may delete a registration that is no longer waiting.

## Setting it up

The hub's Setup › *Install configuration* creates the steward role and imports and publishes the workflow. By hand:

```
POST /ebx-reference-data/rest/v1/governance/setup    (administrator; creates the role)
import seed/workflow-RefDataChangeRequest.json with the workflow modeling tools, publish as RefDataChangeRequest
import seed/workflow-RefDataRegistration.json, publish as RefDataRegistration
```

Then add the approvers to the role `ReferenceDataSteward` in the EBX directory.
`GET /rest/v1/governance` reports the mode, the role, whether the workflow is published and whether you may approve.

## API and MCP

| Call | Tool | |
|---|---|---|
| `GET /v1/whereused/{table}/{key}` | `refdata_where_used` | referring records, grouped, with `deletable` |
| `POST /v1/changes` `{action, table, key?, reason}` | `refdata_request_change` | launches a request; answers the work item URL (409 for a delete of a used record) |
| `GET /v1/governance` | `refdata_governance` | |
| `POST /v1/registrations` `{domainId, label, scope, …, initialValues, reason}` | `refdata_register_domain` | 201: the registration, status Submitted (or Blocked with the reason) |
| `GET /v1/registrations[?status=]`, `GET /v1/registrations/{id}` | `refdata_list_registrations` | with `youMayDecide` / `youMayWithdraw` |
| `POST /v1/registrations/{id}/decision` `{decision: approve\|reject, note}` | `refdata_decide_registration` | 403 for a self-approval or a non-steward |
| `GET /v1/catalog`, `GET /v1/catalog/gate/{table}` | `refdata_catalog_status` | the hub in the Data Catalog; one table's quality gate |
| `POST /v1/catalog/sync[?dryRun=true]` | `refdata_catalog_sync` | stewards: assets, columns, quality rules, glossary terms |

## The Data Catalog (optional)

With the Data Catalog accelerator (`ebx-data-catalog`) on the same server, Setup › 5 (or `POST /v1/catalog/sync`,
stewards) publishes the hub to it:

- **Assets**: one per reference table, source `EBX_REFHUB`, business domain `REFERENCE`, key
  `EBX_REFHUB:ReferenceData/ReferenceDataHub/root/<Table>`, with its columns, row count and link.
- **Data quality rules** (origin IMPORT, run by the catalog daily): the code format of each standard (ISO 3166-1/-2,
  ISO 4217, ISO 639-1, ISO 20275, GLEIF RA, ICD-10-CM, GS1), completeness of codes that are not keys, retired codes
  with an end date and a successor or a note, and on the crosswalk's values: a label, and Global values tied to their hub
  record. Rules that already exist keep the catalog's settings and scores.
- **Pipeline gate**: each new asset gets gate mode `WARN` and a minimum score of 95 (`ExchangeRate` also an expected
  refresh every 72 hours). `GET /v1/catalog/gate/{table}` answers PASS, WARN, BLOCK or NONE with the reasons, with the
  catalog's own checks (score below the minimum, failing high or critical rule, volume or freshness anomaly, open P1
  ticket); the catalog's `GET /ebx-data-catalog/rest/v1/gate?asset=<key>` answers the same and records the check.
  The Crosswalk checks it before any list leaves the hub (publish, distribute): BLOCK refuses, WARN goes on with the
  reasons in the answer. Set an asset to `BLOCK` in the catalog to stop distribution while its quality is bad.
- **Glossary**: one approved term `RD_<domain>` per reference domain (definition from the description, scope, standard
  and publisher), linked from the domain's *Glossary term*.

Owners, stewards, tags, trust, certification and scores stay the catalog's: a new sync updates names, descriptions,
row counts and status only. JVM properties: `ebx.refdata.catalog.dataspace` / `.dataset` (DataCatalog),
`.source` (EBX_REFHUB), `.domain` (REFERENCE), `.gateMode` (WARN), `.gateMinScore` (95).

## Data model maintenance

`tools/governance_xsd.py` adds the lifecycle group, the trigger, the toolbars and the lock to the data model; it is
idempotent and `tools/export_config.py` runs it after every export from the Data Model Assistant, so a model edited
there keeps its governance. `tools/test_local.sh` fails if the model lost it.
