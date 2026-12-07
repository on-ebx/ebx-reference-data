# Performance

## Results (1.1.0)

Measured on 4 December 2026 on a developer workstation (macOS, EBX 6.3 development workspace, one Tomcat, the full hub loaded:
76,587 ICD-10-CM codes, 5,046 subdivisions, 2,125 exchange rates, 759 UCUM units…). Every request authenticated with
Basic credentials, as an integration would; latencies are measured by the client, server and network included.

**Mixed load** (the weighted mix of `tools/bench.py`: lookups, validations, searches, pages of 200 records, hierarchy,
conversions, GS1 parsing, MCP tool calls):

| Concurrency | Requests | Throughput | Errors | p50 | p95 | p99 |
|---|---|---|---|---|---|---|
| 1 | 3,919 in 15 s | 261 req/s | 0 | 3.2 ms | 7.5 ms | 10.4 ms |
| 6 | 30,023 in 20 s | 1,501 req/s | 0 | 3.4 ms | 8.4 ms | 14.1 ms |

**Single calls** (40 sequential calls each):

| Call | p50 | p95 |
|---|---|---|
| `GET /v1/status` | 1.0 ms | 2.7 ms |
| lookup package by GTIN / by UPC | 2.4 / 3.2 ms | 2.6 / 3.9 ms |
| lookup ICD-10-CM code, found / not found (76,587 codes; direct key access) | 3.0 / 2.7 ms | 3.5 / 3.4 ms |
| search ICD-10-CM with no match (full scan) | 3.2 ms | 4.5 ms |
| search UCUM "gram" (page of matches, 20 KB) | 4.6 ms | 5.6 ms |
| currency conversion at a past date | 2.8 ms | 3.8 ms |
| ICD-10-CM hierarchy with 200 children | 3.1 ms | 3.7 ms |
| GS1 element string, raw form | 2.1 ms | 2.4 ms |
| page of 200 countries with all their fields | 9.1 ms | 18.4 ms (at concurrency 6) |

**Bulk read**: the whole ICD-10-CM table (76,587 records) read through the API in pages of 200: **2.6 s**
(383 pages). Keyset paging keeps the cost of a page flat: a page at the end of the table answers in 2.1 ms (p50).

## Governance (1.2.0)

- Where used of a widely referred record (France: 409 referring records across the hub and two other datasets, 7
  dataspaces): **135 ms**. It runs only on the change request page and before a delete, never on reads.
- The delete guard costs one where-used count per deleted record; creates and changes only check the session (cached).
- Mixed load after governance, same workstation: 1,232 req/s at concurrency 6, p95 10.6 ms (1.1.0: 1,501 req/s). Reads
  do not touch the governance code; `/status` went from 1.0 to 1.8 ms in the same run, so most of the gap is other load on
  the shared Tomcat at the time. Re-run `tools/bench.py` on an idle server before quoting it.

## Tuning done for 1.1.0

| Change | Before | After |
|---|---|---|
| Lookup on a primary key: direct key access instead of a filtered scan | ICD-10-CM miss p50 6.1 ms, p95 7.5 ms | p50 2.7 ms, p95 3.4 ms |
| Serialization plan of a table cached instead of walking the model for every record | rebuilt per record | once per table |
| EBX's minimum page size (3) handled by the module | `limit` 1 or 2 failed with 500 | any `limit` from 1 to 200 |

## What makes it fast

- Keyset paging on the primary key (`RequestPagination.getNextPage`): no offset, so page 383 costs what page 1 costs, and
  a record added or removed between two pages neither repeats nor skips another.
- The serialization plan of a table (which fields, groups, foreign keys) is computed once and cached per data-model node
  (weak keys, so a republished model is picked up).
- `GET /v1/sources` is cached 30 s per dataset and user; the GS1 Application Identifier table is cached 10 minutes.
- A lookup on a table's primary key is a direct key access (constant time, permission checked); other code fields
  (alpha-3, numeric, GTIN, UPC…) use one filter each. Searches are one `osd:contains-case-insensitive` filter on the key
  and label fields.
- No library, no reflection, no JSON framework: a small reader and writer (`MiniJson`, `JsonOut`).
- Refresh jobs run on their own small pool (2 threads by default) with a bounded queue (20): a burst of refresh
  requests answers 503 instead of taking request threads.

## Limits and tuning

| Setting | Default | |
|---|---|---|
| page size (`limit`) | 50, max 200 | larger pages are clamped |
| `-Debx.refdata.jobs.threads` | 2 | parallel refresh jobs; one job per source at a time |
| `-Debx.refdata.bridgeTimeoutSeconds` | 600 | longest connector call of a job |
| MCP body / batch | 256 KB / 20 messages | |

Throughput grows with Tomcat's thread pool and the CPU; latency is dominated by EBX authentication and permission
resolution, which the module does not bypass. For very high lookup rates (thousands per second from one system), give
that system a bearer token (cheaper than Basic) and cache answers on its side: reference data changes at most daily.

## Run it on your server

```
EBX_AUTH=user:password python3 tools/bench.py https://ebx.example.com --levels 1,8,32 --seconds 30 --json bench.json
```

It only reads. Run it outside business hours on a production server; it exits 1 when any call failed.
