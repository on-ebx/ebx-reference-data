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
| Crosswalk: categories (`XwCategory`) | id | Groups of domains (Geography, Finance, Person…) and who owns them. |
| Crosswalk: domains (`XwDomain`) | id | A list of values. **Reference**: the enterprise list. **Application**: one application's list, mapped to a reference domain (`parentDomain`), loaded from the application's connector (`application` = connector id, `inboundMapping` = mapping label or id). |
| Crosswalk: reference values (`XwReferenceValue`) | domain, code | The golden values: label, language, golden flag, parent (hierarchies such as Common law under Married), synonyms (other code forms and names, separated by `|`). Hub-backed domains are synchronised from their hub table. |
| Crosswalk: response attributes (`XwAttribute`) | domain, name | What a value answers with (country code alpha-3, status, capital…). `hubField` reads it from the hub record (a group path such as `lifecycle/status` is allowed). |
| Crosswalk: attribute values (`XwAttributeValue`) | domain, code, attribute | Typed-in answers for domains that are not hub-backed. |
| Crosswalk: application values (`XwApplicationValue`) | domain, sourceCode | Each code an application sent: its label, status (Unmapped, Proposed, Mapped, Rejected), proposed and approved reference value, method, confidence, other candidates, who approved it and when, first and last seen, loads. |

Rules enforced by the crosswalk trigger, on every channel (form, import, connector feed, REST, workflow):
a reference domain has no reference domain above it; an application domain has one, of kind Reference, and names its
application; only a reference domain is backed by a hub table; reference values and attributes belong to a reference
domain; an attribute value answers a declared attribute, for an existing value, in the attribute's type; an application
value maps only to values of its own reference domain; *Mapped* needs a value and records who approved it and when.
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
| `GET /`, `/queue`, `/domains/{domain}` | Overview and coverage, review queue, values. |

MCP tools on `/ebx-reference-data/rest/mcp`: `crosswalk_coverage`, `crosswalk_resolve`, `crosswalk_translate`,
`crosswalk_lineage` (refused on sensitive domains), `crosswalk_review_queue` (read-only) and `crosswalk_request_review`
(starts a change request; agents never map a code themselves).

## Scale

Codes are looked up by primary key, never through an XPath built from them; loads are batched in one transaction per
call (10,000 codes at most); matching compares an application code with the values of one reference domain only.
Tens of thousands of domains are supported the same way: each domain is a row, each value a row.

## Demo

Setup › 4 · Reference Data Crosswalk demo installs four categories, five reference domains (countries and currencies
synchronised from the hub, gender, marital status, identity documents), four fictional applications (Northwind CRM,
Tailspin ERP, Contoso Billing, Fabrikam HR) as sample-file connectors with their inbound mappings, and runs the first
load and matching. Demo data only. `tools/crosswalk_seed.py` writes it.
