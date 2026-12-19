# AGENTS.md — EBX Reference Data Hub

Instructions for AI coding agents (Claude Code, Codex, Cursor…) and for the people who drive them. Read this first, then
[`ebx-reference-data/GUIDE.md`](ebx-reference-data/GUIDE.md) (developer guide: layout and the rules the code keeps).

## What this repository is

One EBX module, `ebx-reference-data` (war, Java 8 bytecode, no third-party jar), for **EBX 6.3**. It creates and governs
public and industry reference data (ISO 3166, ISO 4217 + ECB rates, ISO 639-1, ISO 20275, NAICS/GICS, ICD-10-CM, UCUM,
openFDA, PubChem, GS1), the **Reference Data Crosswalk** (application code lists mapped to the enterprise lists, with
matching, steward review, languages and lineage), a hub page inside EBX, a REST API (OpenAPI 3) and an MCP server.

- Dataspace `ReferenceData`, dataset `ReferenceDataHub` (model: `WEB-INF/ebx/schemas/ReferenceDataHub.xsd`, packaged in
  the module, not edited in the DMA), perspective `ReferenceDataHub`.
- REST: `/ebx-reference-data/rest/v1/...` · OpenAPI: `/ebx-reference-data/rest/v1/openapi.json` ·
  MCP (JSON-RPC, 33 tools): `/ebx-reference-data/rest/mcp` · Hub page: `/ebx-reference-data/www/refhub/index.html`.
- Every feed runs through the **connector accelerator** (`ebx-connectors` ≥ 1.1 in the same Tomcat). Last verified with
  ebx-connectors 1.5.0-77-g19b7dd7 and ebx-data-catalog 1.8.1 (11 Dec 2026). The Data Catalog is **not** required.

## Prerequisites on your machine

- An EBX 6.3 server or development workspace (Tomcat 10.1, EBX `lib/` with `ebx.jar`), with `ebx-connectors` deployed.
- JDK 8+ (`javac --release 8`), git, bash, python3, zip, rsync. Outbound HTTPS from the server to the publishers listed
  in the README (only needed for refreshes and seeding).
- An EBX administrator account for Setup. Never put a password in a command line, a file in the tree, or a prompt:
  `tools/smoke.sh` and `tools/bench.py` read `EBX_AUTH` from the environment.

## Build, test, install — the order that works

```bash
export EBX_LIB_DIR=/path/to/ebx-server/lib           # folder holding ebx.jar (or ebx-lib.jar)
bash tools/test_local.sh                             # offline gate: Java build + tests, JSON, OpenAPI drift, page lint, secrets
cd ebx-reference-data && ./build.sh && cd ..         # target/classes only (quick compile)
bash tools/package.sh                                # dist/ebx-reference-data-<version>.war/.zip/.sha256 (refuses a dirty tree)

# A) standard server: copy the war beside ebx.war
bash tools/install.sh war /path/to/tomcat/webapps
# B) development workspace (modules served from folders): Tomcat MUST be stopped
EBX_WORKSPACE=/path/to/workspace bash tools/install.sh workspace

# restart Tomcat, then
EBX_AUTH=admin:<password> bash tools/smoke.sh http://localhost:<port>
```

`test_local.sh` must pass before any commit. `EBX_SKIP_JAVA=1` skips the Java part and is never a pass.

## First run on a local EBX (what to check)

1. After the restart, `GET /ebx-reference-data/rest/v1/status` answers 200 with the version and `installation` details;
   the kernel log has no `ebx-reference-data` error. The `ReferenceData` dataspace and the perspective exist.
2. EBX › perspective **Reference Data Hub** › **Setup**: *Install configuration* → *Load static data* → tick domains →
   *Simulate selected* (writes nothing) → *Seed selected* → optional *Derive GS1 identifiers* → optional *Install the
   crosswalk demo* (four **fictional** applications: Northwind CRM, Tailspin ERP, Contoso Billing, Fabrikam HR).
3. Expected after a full seed (reference counts on our 8100 instance): 7 continents, 250 countries, 5,046 subdivisions,
   200 currencies, 114 languages, 3,599 legal forms, 1,138 registration authorities, about 91,000 records in all.
4. `tools/smoke.sh` all green; in the hub page, Sources › *Simulate* on any card shows a dry-run line with 0 errors;
   Crosswalk tab › Resolve `CNTRY` + `Deutschland` → `DE Germany`.
5. Registration check (1.6): Crosswalk tab › *Register reference data* (Local, e.g. `DEMO_SEGMENT` with two values) as
   one user, then approve it as another steward (the requester's own *Approve* is refused: four eyes); the domain then
   appears in the coverage list. Agents: `refdata_register_domain` / `refdata_decide_registration`.
6. MCP check: `POST /ebx-reference-data/rest/mcp` with `{"jsonrpc":"2.0","id":1,"method":"tools/list"}` (same-origin
   session or Basic auth, header `X-Requested-With` on POSTs) lists 33 tools.

## Where things are generated (do not hand-edit the outputs)

| Output | Generator | Notes |
|---|---|---|
| `ReferenceDataHub.xsd` config / crosswalk / financial-markets tables | `tools/config_xsd.py`, `tools/crosswalk_xsd.py`, `tools/markets_xsd.py` | idempotent; then run `tools/governance_xsd.py` |
| Lifecycle group, delete guard, toolbars, key lengths | `tools/governance_xsd.py` | `KEY_LENGTHS`: every primary key needs a `maxLength` (`--check` refuses one without) |
| `RefHubUsage.xsd` (usage statistics) | `tools/usage_xsd.py` | `--check` in the gate |
| `openapi.json` | `tools/gen_openapi.py` | the gate fails when it drifts from the code |
| `www/refhub/seed/crosswalk.json` (demo) | `tools/crosswalk_seed.py` | demo data only |
| `www/refhub/icons/*.svg` | `tools/menu_icons.py` | every perspective item must have an icon (a test checks the files exist) |
| feeds, workflow, seeds exported from a running EBX | `tools/export_config.py` | review `git diff`; keep the `RefHub:` label prefix on feeds |

## Rules (keep them; reviewers check)

- **No library in the war**, Java 8 bytecode, EBX APIs only.
- **The caller's permissions, always**: every read/refresh uses the caller's `Session`; never a system session on a
  user's behalf. No secret is forwarded anywhere.
- XPath from user input only via `Checks.literal` after a pattern check. Bounded inputs (page ≤ 200, MCP body ≤ 256 KB).
- Governance: master changes go through a change request and a steward; codes in use are **retired**, never deleted.
- Demo data only. No customer names, brands or people in code, seeds, docs, tests or screenshots; fictional apps only.
- Product name is **EBX** ("ON EBX" is the company / logo only).
- New reference lists are **registered** (workflow `RefDataRegistration`, Global / Hybrid / Local), never created by hand in
  `XwDomain`; registrations are written by the module only.
- Test destructive operations in a **child dataspace** you create for the purpose, never in `ReferenceData` itself.

## Gotchas we hit (save yourself the hour)

- **Hot redeploy is not enough** after a Java or model change: the hub schema keeps triggers from the stopped class
  loader ("web application instance has been stopped already"). Restart Tomcat (or at least republish the model).
- After republishing the hub model, **republish dependent models** that map to hub tables (e.g. a Higher Ed model
  failed with "Unlimited-length strings are not supported" until every hub key had a `maxLength` — fixed in 1.4.1).
- EBX SQL in the crosswalk overview: group by FK columns with `FK_AS_STRING(t.domain)`; `"language"` is reserved, quote it.
- `customCSS_atlasIconUrl` is not a String: set it with `schemaNode.parseXsString(url)`.
- `POST /v1/setup/perspective` (admin) deletes and reinstalls the perspective; section headers carry no icon (EBX).
- Static pages served from **another** module (e.g. under `ebx-connectors/www/...`) disappear when that module is
  upgraded. The hub serves its own page and icons from `/ebx-reference-data/www/refhub/`; keep it that way.
- First Data Services / REST call after a restart can take 20–30 s (warm-up), not a failure.

## Commits and releases

- Small commits, imperative subject, mention the version when bumping (`1.5.3: …`). Run `tools/test_local.sh` first.
- Release: update `docs/RELEASE-NOTES.md` and `pom.xml` version → commit → `git tag v<version>` → `bash tools/package.sh`
  → `gh release create v<version> dist/… --notes-file …` (see GUIDE.md › Release). Tags/releases are created by the
  maintainer; an agent prepares the commit, the dist files and the notes, and hands over the exact commands.

## Docs map

README (overview, quick start) · `ebx-reference-data/GUIDE.md` (developer) · `docs/OPERATIONS.md` · `docs/USER-GUIDE.md`
(installation: what gets created; illustrated Crosswalk chapter) · `docs/CROSSWALK.md` · `docs/GOVERNANCE.md` ·
`docs/CONFIGURATION.md` · `docs/UPGRADE.md` · `docs/PERFORMANCE.md` · `docs/RELEASE-NOTES.md` · `SECURITY.md`.
