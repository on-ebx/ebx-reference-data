# Reference Data Crosswalk

The crosswalk maps the code lists each application uses (its countries, currencies, genders, marital statuses,
document types…) to the enterprise reference lists governed in the hub. Applications keep their own codes; EBX knows
what each one means, proposes the mapping of every new code, has a steward approve it, and answers applications and AI
agents that ask what a code means or what it is called in another application.

It is part of the hub dataset (release 1.4) and reuses the other accelerators: the hub's ISO tables are the reference
lists of hub-backed domains, the connector accelerator loads each application's codes (inbound mapping) and sends the
approved crosswalk back (outbound operation), and the hub's governance (master lock, change requests, four eyes, where
used, delete guard) applies to every crosswalk table.

## Model

| Table | Key | What it holds |
|---|---|---|
| Crosswalk: categories (`XwCategory`) | id | Groups of domains (Geography, Finance, Person…), who owns them, and optionally the EBX role that decides their mappings (`stewardRole`; empty = the hub's steward role, one steward group for everything). A domain belongs to exactly one category. |
| Crosswalk: domains (`XwDomain`) | id | A list of values. **Reference**: the enterprise list. **Application**: one application's list, mapped to a reference domain (`parentDomain`), loaded from the application's connector (`application` = connector id, `inboundMapping` = mapping label or id). |
| Crosswalk: reference values (`XwReferenceValue`) | domain, code | The golden values: main label and its language, golden flag, parent (hierarchies such as Common law under Married), synonyms (other code forms and names, separated by `|`). Hub-backed domains are synchronised from their hub table. |
| Crosswalk: value labels (`XwValueLabel`) | domain, code, language | The label of a value in another language (fr, fr-CA…), with a description and its own synonyms. |
| Crosswalk: response attributes (`XwAttribute`) | domain, name | What a value answers with (country code alpha-3, status, capital…). `hubField` reads it from the hub record (a group path such as `lifecycle/status` is allowed). |
| Crosswalk: attribute values (`XwAttributeValue`) | domain, code, attribute | Typed-in answers for domains that are not hub-backed. |
| Crosswalk: application values (`XwApplicationValue`) | domain, sourceCode | Each code an application sent: its label, status (Unmapped, Proposed, Mapped, Rejected), proposed and approved reference value, method, confidence, other candidates, who approved it and when, first and last seen, loads. |

## Languages

Every reference value has a main label (its language in `language`) and one label per other language in Crosswalk:
value labels. A reference domain lists the languages each golden value must have (`languages`, e.g. `en,fr`; the first
is the main label's); the Crosswalk tab and the overview API count the values still missing a label in each language,
and the badge opens the labels to complete. An application domain's `languages` says which language its labels are in
(Contoso Billing: `fr`).

- **Answers in the caller's language**: `lang=fr` on resolve, translate, values, queue, export and lineage (MCP:
  `lang` on `crosswalk_resolve` and `crosswalk_translate`) returns the French label, falls back from `fr-CA` to `fr`, then
  to the main label. Every answer also carries `labels` (all languages) so an application can store them.
- **Matching in every language**: labels and synonyms of every language are names for matching. "Allemagne", "Espagne",
  "États-Unis d'Amérique" or the misspelt "Itlaie" find DE, ES, US and IT as surely as the English names.
- The demo installs French labels for gender, marital status and identity documents (written for it) and for the
  countries and currencies the hub holds (from the iso-codes translations, LGPL-2.1, via `tools/crosswalk_seed.py`).

Rules enforced by the crosswalk trigger, on every channel (form, import, connector feed, REST, workflow):
a reference domain has no reference domain above it; an application domain has one, of kind Reference, and names its
application; only a reference domain is backed by a hub table; reference values and attributes belong to a reference
domain; an attribute value answers a declared attribute, for an existing value, in the attribute's type; an application
value maps only to values of its own reference domain; *Mapped* needs a value and records who approved it and when;
a value label is for an existing value, in an ISO 639-1 language; in the master dataspace, a category with a steward
role lets only that role (or an administrator) decide its domains' mappings.
The hub's governance applies too: in the master dataspace only stewards and administrators write directly.

## Matching

Every new application code gets a proposal from five rules; the strongest wins.

| Rule | Confidence | Example |
|---|---|---|
| Approved elsewhere: a steward already mapped the same code or label in another application of the same reference domain | 99 | Holland (Fabrikam HR) after a steward mapped Holland (Contoso Billing) to NL |
| Exact code; another code form of the value (alpha-3, numeric…) | 100; 98 | US; USA, U.S.A., 840 |
| Exact name: label, native or official name, synonym; every word of the label in the application's label | 97; 85 | Deutschland → DE; United States of America → US |
| Close spelling (Standard and Loose policies): at most one edit in five letters, a swap counts as one | up to 90 | Itlay → IT |
| Abbreviation (Standard and Loose): initials, prefix, a single first letter unique in the list, letters in order | 85, 80, 75, 70 | U.K. → GB, FRAN → FR, M → male, DRV → DL |

Text is compared without accents, case, dots and apostrophes. A proposal at or above the domain's *Approve
automatically from* threshold is mapped at once (`approvedBy` = matching), unless two values tie. **Sensitive** domains
(values that describe people) are always reviewed, whatever the threshold. A wrong exact code is exactly what review is
for: in the demo, Fabrikam HR's marital status P means *Partner*, while HL7's P is *Polygamous*; the steward maps it to T.

## Review

- **Stewards** work in the hub page's Crosswalk tab (queue: Approve, Map to…, ✕ reject) or in EBX on *Waiting for review*.
- **Everybody else** requests a review: `POST /v1/crosswalk/domains/{domain}/review` or *Request a review* in the queue
  starts the change request workflow with action `review`: a child dataspace where the requester decides
  (`?ds=<child>` on the page and the API), then a steward approves with four eyes and the change is merged.

## Using it

REST, under `/ebx-reference-data/rest/v1/crosswalk` (contract in `openapi.json`):

| Call | Answer |
|---|---|
| `GET /resolve/{domain}/{code}` | Application domain: the approved value of that code (or why there is none). Reference domain: the value any text stands for, with a confidence. With the response attributes. |
| `GET /translate?from=&code=&to=` | The code in another application's terms (or the reference code). |
| `GET /lineage/{domain}/{code}` | Hub record, every application code mapped or proposed, who approved it, the connector mappings. |
| `GET /export/{domain}`, `POST /domains/{domain}/publish` | The approved crosswalk of one application; publish sends it through the connector's write operation (`dryRun` by default). |
| `POST /domains/{domain}/load`, `/connector`, `/propose`, `/decide`, `/sync` | Load codes, load through the connector, match, decide, synchronise a hub-backed domain. |
| `GET /?category=&q=&offset=&limit=`, `/queue`, `/domains/{domain}` | Overview (one page of domains, totals, categories, missing translations), review queue, values. |

MCP tools on `/ebx-reference-data/rest/mcp`: `crosswalk_coverage`, `crosswalk_resolve`, `crosswalk_translate`,
`crosswalk_lineage` (refused on sensitive domains), `crosswalk_review_queue` (read-only) and `crosswalk_request_review`
(starts a change request; agents never map a code themselves).

## New values (1.7)

- **New values**: `POST /v1/crosswalk/domains/{domain}/values` (MCP `crosswalk_add_value`) adds a value to a Local or
  Hybrid domain (origin Local). Without a code, the domain's *Code pattern* gives the next one (`SEG-{0000}` → SEG-0001,
  SEG-0002...; *Next number* keeps the count). Global and Linked lists change at their source.
- New values in the master are for stewards (the master lock); others go through a change request.

## Registering a new list

New reference domains (Global, Hybrid or Local) are registered through the governed workflow `RefDataRegistration`,
by people and by AI agents alike: see [GOVERNANCE.md › Registering new reference data](GOVERNANCE.md). Each value has an
**origin**: Global (from the publisher, through a hub table) or Local (added by your organisation).

## Distributing a list to any target

`POST /v1/crosswalk/domains/{domain}/distribute?connector=<id>&operation=<write operation>&dryRun=false` (MCP
`crosswalk_distribute`, which needs `dryRun: false` and `confirm: true`) sends a reference domain's values, with their
labels in every language, synonyms, origin, status, parent and response attributes, to any write operation of any
connector of the connector accelerator: a database table, a file drop, a SaaS API, another EBX. It runs with the
caller's permissions on the connector; `GET /v1/crosswalk/domains/{domain}/list` shows the same document. The Data
Catalog's quality gate of the domain's hub table (or of the crosswalk's values) is checked first: BLOCK refuses, WARN
reports. Domains that describe people are distributed from EBX only. *Publish* (an application's approved crosswalk back
to that application) checks the same gate.

## Scale

Sized for about 8,000 reference domains, each with its own applications and values, in every language required.
Codes are looked up by primary key, never through an XPath built from them; loads are batched in one transaction per
call (10,000 codes at most); matching compares an application code with the values of one reference domain only; the
overview counts with SQL aggregates and returns one page of domains (filter by category and text); the review queue is
sorted by EBX and read only as far as the page.

Measured on the 8100 environment (in a change request's dataspace, removed afterwards): 8,000 reference domains in 20
categories, 8,000 application lists, 80,000 reference values, 40,000 French labels, 64,000 application codes.

| Operation | Time |
|---|---|
| Load 8,000 domains / 80,000 values / 64,000 codes (REST, batches of 1,000 to 5,000) | 0.5 s / 3.8 s / 4.1 s |
| Overview, first page / page 200 of 8,000 domains (totals included) | 89 ms / 56 ms |
| Overview filtered by category and text | 64 ms |
| Review queue, first 100 of 64,000 | 15 ms |
| Match one application list (8 codes) / 50 lists (400 codes) | 14 ms / 0.44 s |
| Resolve, translate, lineage | 4 to 6 ms |

All 8,000 lists match in about 70 seconds, one call per list. With more than nine categories the tab shows them as a
list instead of chips.

## Demo

Setup › 4 · Reference Data Crosswalk demo installs four categories, five reference domains (countries and currencies
synchronised from the hub, gender, marital status, identity documents), four fictional applications (Northwind CRM,
Tailspin ERP, Contoso Billing, Fabrikam HR) as sample-file connectors with their inbound mappings, and runs the first
load and matching. Demo data only. `tools/crosswalk_seed.py` writes it.

Setup › 7 · Licensed-list demo shows a **subscribed, licensed** list with fictional data: "Lakeshore Industry Codes"
(152 codes) from the invented provider "Lakeshore Business Data", registered as the Hybrid domain `DEMO_LAKESHORE`
(licence: Northwind only; renewal in 30 days, which raises the renewal warning). A second steward approves it, the
feed loads the provider's codes (origin Global), and the second button adds two of your own sub-codes (`LAK-001`,
`LAK-002`, origin Local). `crosswalk_distribute` to Northwind passes; to any other application it answers 403 with the
licence. `tools/licensed_demo_seed.py` writes `seed/demo-licensed.json`.

## Taxonomies in the Ontology module (1.7.1)

The hub keeps the **codes**; the Ontology module keeps the **meaning**. Setup › 8 (or `POST /v1/taxonomy/sync`,
`refdata_taxonomy_sync`) publishes each reference list as a concept scheme `rh_<list>`: the list is the top concept,
each value a concept `rh.<list>.<code>` with its code as notation, its English and French labels, its synonyms and
other-language labels as alternative labels, and its parent as broader concept. In the ontology, stewards add
definitions and relations, the knowledge graph links the concepts to master data, and the exports (Turtle, JSON-LD)
carry them. The sync is one-way and idempotent; edit the codes in the hub, the meaning in the ontology.

An inherited hierarchy view (below) and a taxonomy answer different questions: a view arranges the same codes in
another tree for systems that consume codes; a taxonomy gives concepts meaning for people, the catalog and agents.

## Alternative hierarchies: inherited hierarchy views (planned, 1.8)

An alternative hierarchy will be an **inherited dataset** of `ReferenceDataHub`: it inherits every list and value, and a
steward changes only parents there (and adds grouping nodes that exist only in the view). The provider's hierarchy in
the master is never changed, and every refresh of the master flows into the view. A workflow creates the view in a
change-request dataspace and a second steward approves it; it is published as a sub-menu of the perspective, a catalog
asset and a glossary term, and the REST and MCP calls take a `view` to read it.

