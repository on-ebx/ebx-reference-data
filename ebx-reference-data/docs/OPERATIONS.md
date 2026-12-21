# Operations

## Install

| Server | Command |
|---|---|
| Standard EBX (Tomcat) | `tools/install.sh war <tomcat>/webapps` from the release zip: copies `ebx-reference-data.war` atomically, keeps the previous one as `.bak-<date>` |
| Development workspace | `EBX_WORKSPACE=<workspace> tools/install.sh workspace` from a checkout, Tomcat stopped (`EBX_SERVER_DIR=<Tomcat base>` when the server folder is not in the workspace) |
| Other application servers | deploy `ebx-reference-data.war` beside `ebx.war` as any EBX module |

Then check it: `EBX_AUTH=user:password tools/smoke.sh https://ebx.example.com` (read-only, plus a refresh dry run;
`SMOKE_REFRESH=0` skips that one). Set `EXPECT_VERSION=1.1.0` to make sure the right build answers.

At startup the module creates, when absent, the `ReferenceData` dataspace, the `ReferenceDataHub` dataset and the
Reference Data Hub perspective. It never changes them once they exist. To bring an existing perspective to the
current release: `POST /ebx-reference-data/rest/v1/setup/perspective` as an administrator (manual menu changes are
lost). The full list of what the installation and Setup create: USER-GUIDE.md › Installation.

## Requirements

- EBX 6.3, Java 8 or later (the classes are Java 8 bytecode). No Java library is added: the war carries none.
- The connector accelerator (`ebx-connectors`) 1.1 or later, in the same Tomcat: it runs every feed. API refreshes
  use its in-JVM bridge (MBean `com.on.ebx.connectors:type=InJvmMcp`), present since its MCP release.
- Outbound HTTPS from the server to the publishers you refresh from (see README).

## Configuration (JVM system properties)

| Property | Default | Effect |
|---|---|---|
| `ebx.refdata.install` | `true` | `false`: never create the dataspace and dataset |
| `ebx.refdata.perspective` | `true` | `false`: never create the perspective |
| `ebx.refdata.mcp` | `true` | `false`: the MCP endpoint answers 404 |
| `ebx.refdata.allowedOrigins` | (empty) | extra `scheme://host:port` origins accepted by the CSRF guard (public URL behind a proxy) |
| `ebx.refdata.jobs.threads` | `2` | refresh jobs running at once |
| `ebx.refdata.bridgeTimeoutSeconds` | `600` | longest connector call of a refresh job |
| `ebx.refdata.connectorsBaseUrl` | the server itself | HTTP fallback when the connector accelerator runs elsewhere |
| `ebx.refdata.nlmBaseUrl` | `https://clinicaltables.nlm.nih.gov/api` | paging plan of ICD-10-CM and UCUM |
| `ebx.refdata.governance` | `enforced` | `open`: anybody with write access edits the master directly (see GOVERNANCE.md) |
| `ebx.refdata.governance.masterDataspaces` | `ReferenceData` | dataspaces changed only through approved change requests |
| `ebx.refdata.stewardRole` | `ReferenceDataSteward` | role that approves change requests |
| `ebx.refdata.deleteGuard` | `true` | `false`: a delete no longer checks the records that refer to it (bulk clean-ups) |
| `ebx.refdata.fourEyes` | `true` | `false`: a requester may approve their own change request |
| `ebx.refdata.usage` | `true` | `false`: calls are not recorded (no usage dataset is created) |
| `ebx.refdata.usage.retentionDays` | `30` | days the individual calls are kept; the daily totals stay |

## Monitoring

- `GET /ebx-reference-data/rest/v1/status`: version, commit, build time, installation state (any signed-in user).
- `GET /ebx-reference-data/rest/v1/sources`: per source, record count, last refresh, cadence; a source whose last refresh is
  older than its cadence is what to alert on.
- `GET /ebx-reference-data/rest/v1/jobs`: refresh jobs of the last 24 hours (the caller's; all of them for an administrator).
- **Usage** (1.7): every call to the REST API, the MCP server and the hub page is counted in the dataset
  `RefDataUsage / RefHubUsage` (kept apart from the governed master: no history, no change request): *Usage: calls*
  (one row per call: who, application from the `X-RefHub-Consumer` header, channel, operation, reference data, status,
  time; purged after the retention) and *Usage: daily totals*. Nothing of the request body or the answer is kept.
  Hub page › *Usage*, `GET /v1/usage` and MCP `refdata_usage` (stewards) show calls per reference data, consumer,
  application, channel and operation, refused and failed calls, and the reference domains nobody called.
  With the Insight add-on (`ebx-addon-dpra`), Setup › 6 installs indicators and the dashboard *Reference Data Hub usage*
  (computed every day at 06:00, with history), on the function *[RefHub] Calls* the module registers a minute after start.
  The install (`POST /v1/setup/insight/install`, administrators) writes only the module's own Insight records; the
  dashboard's owner is the administrator profile and the steward role views it.
  Publish to the catalog writes each hub table's calls of the last 30 days into the asset's *Queries (30 days)*.
- Log lines start with `[refdata]` in the EBX kernel log and in `ebx-reference-data.log`. An error answer of the API never
  carries a stack trace; the log has it.

## Scheduling refreshes

Either the workflow *[Reference Data Hub] Refresh from open sources* (installed by Setup) on an EBX schedule, or an external
scheduler calling the API with a service account that may write `ReferenceData`:

```
curl -fsS -u "$EBX_SERVICE" -X POST https://ebx.example.com/ebx-reference-data/rest/v1/sources/CURRENCIES/refresh
curl -fsS -u "$EBX_SERVICE" https://ebx.example.com/ebx-reference-data/rest/v1/jobs/<jobId>
```

A job ends `OK`, `PARTIAL` (some keys or pages failed: the job lists up to 20 errors) or `FAILED`. Only one job per source
runs at a time (409 otherwise); when the queue is full the API answers 503.

## Backup and restore

The reference data is EBX data in the `ReferenceData` dataspace: it is in your EBX backups. Before a big refresh, create a
snapshot of the dataspace (or refresh into a child dataspace and merge after review).

## Uninstall

Remove `ebx-reference-data.war` and restart. The dataspace, dataset and perspective stay (they are your data); delete them in
EBX if you want them gone.

## Troubleshooting

| Symptom | Cause and fix |
|---|---|
| 403 "Cross-site request refused" from a browser page behind a proxy | the proxy rewrites `Host`: forward `X-Forwarded-Host`, or set `ebx.refdata.allowedOrigins` |
| refresh job `FAILED` "connector bridge…" | the connector accelerator is not started or older than its MCP release: update it |
| refresh job `FAILED` "No mapping" | run Setup step 1 (configuration) on this server: the feed is not installed |
| 404 "No table …" | the hub's data model is older than the module: see UPGRADE.md |
| 400 "Cursor no longer valid" | the record that ended the previous page was deleted: restart from the first page |
| hub page shows "Are you signed in to EBX?" | the EBX session expired: sign in again (navigating away from the EBX interface ends the session) |
| structure and barcode fields offer no upload | the digital-asset components installed by Setup are bound to the data model they were exported from: in *Administration › Digital Asset Management › Digital asset components*, set the data model of the `RefHub*` components to this module's model. The hub page does not need them (it draws structures from PubChem and barcodes from the GS1 identifiers). |

## Taxonomies in the Ontology module (1.7.1)

| Property | Default | Meaning |
|---|---|---|
| `ebx.refdata.taxonomy.dataspace` | `AccelOntologies` | Dataspace of the Ontology module's dataset that receives the taxonomies |
| `ebx.refdata.taxonomy.dataset` | `ReferenceOntologies` | That dataset |
| `ebx.refdata.taxonomy.namespace` | `https://example.org/onebx/refhub/` | Base of each scheme's namespace (`<base><list>#`) |

Setup › 8 or `POST /v1/taxonomy/sync` (`{"dryRun": false, "ontologyDataspace": "...", "domains": [...]}`) publishes the
lists; run it after large refreshes, or schedule it. The caller needs write access to the ontology's ConceptScheme,
Concept and Label tables. Without the Ontology module, `GET /v1/taxonomy` answers `available: false` and nothing else
changes.

