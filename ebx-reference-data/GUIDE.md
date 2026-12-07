# ebx-reference-data — developer guide

## Layout

```
ebx-reference-data/                     the EBX module (this folder)
  build.sh                              compiles into target/classes with an EBX lib/ (no Maven); pom.xml does the same with Maven
  src/main/java/com/on/ebx/refdata/
    RefDataModuleRegistration           services, startup installers, REST application, job shutdown
    RefDataInstaller, PerspectiveInstaller   dataspace / dataset / perspective, created only when absent
    HubPageServiceDeclaration, HubPageUserService   one dataset service per hub view (iframe on www/refhub/index.html)
    core/   HubData        reads with the caller's session: tables, keyset pages, lookups, validation, hierarchy, FX
            Gs1            GS1 element strings (bracketed and raw), AI table cached 10 min
            RefreshJobs    background refresh jobs (single feed, NLM paged, one call per key)
            ConnectorsBridge   the connector accelerator's in-JVM MCP bridge, called with the caller's Session
            RefDataService the facade the REST resource and the MCP endpoint share
            Checks         input patterns, XPath literals, check digits (GTIN, LEI), code shapes
            MiniJson, JsonOut   JSON without a library
    rest/   RefDataRestApplication (/rest), RefDataResource (/rest/v1), RefDataMcpEndpoint (/rest/mcp),
            CsrfGuard, SecurityHeaders
  src/main/resources/com/on/ebx/refdata/   perspective definition, openapi.json (generated: tools/gen_openapi.py)
  src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd   the data model
  src/main/webapp/www/refhub/            the hub page, its libraries, map data, seed/ configuration and static data
  src/test/java/                         offline tests (tools/test_local.sh runs them)
  docs/                                  OPERATIONS, USER-GUIDE, UPGRADE, PERFORMANCE, RELEASE-NOTES
../tools/                                version.sh, test_local.sh, package.sh, install.sh, smoke.sh, bench.py,
                                         gen_openapi.py, export_config.py, deployment/ (Tomcat context for a workspace)
```

## Rules the code keeps

- **No library.** The war carries no jar; EBX's own classes (REST Toolkit, JAX-RS, servlet API) are all it uses. Classes
  are Java 8 bytecode. `tools/test_local.sh` fails otherwise.
- **The caller's permissions, always.** Every `Request` gets `setSession`; a direct key access checks
  `getAdaptationAccessPermission`; every field checks `getNodeAccessPermission`. Never use a system session for a read
  or a refresh made on behalf of a user.
- **No secret moves.** Refresh jobs hand the caller's `Session` object to the connector bridge. The REST Toolkit masks the
  `Authorization` header it authenticated, so there is nothing to forward, and nothing should be.
- **XPath from user input** only through `Checks.literal` (picks the quote the value lacks, refuses a value with both)
  after a pattern check (`Checks.SEARCH`, `Checks.CODE`).
- **Bounded everything:** page ≤ 200, search ≤ 100 chars, MCP body ≤ 256 KB and batch ≤ 20, JSON depth ≤ 64, job queue 20.
- **Errors:** `HubData.Refused(status, message)` for anything the caller can fix; anything else is logged with its stack
  trace and answered as a generic 500.
- **The hub page** escapes every data value with `esc()` (also `'` and `` ` ``), accepts only EBX identifiers from its URL,
  and runs under a CSP without eval.

## Build, test, run

```
cd ebx-reference-data && ./build.sh                 # target/classes (EBX_LIB_DIR=<server lib/> when not in a workspace)
bash tools/test_local.sh                            # offline gate: JSON, OpenAPI drift, hub page lint, secrets, Java tests
EBX_WORKSPACE=… bash tools/install.sh workspace     # into a development workspace (Tomcat stopped)
EBX_AUTH=user:password bash tools/smoke.sh http://localhost:8100
EBX_AUTH=user:password python3 tools/bench.py http://localhost:8100
```

Change the API → update `tools/gen_openapi.py`, run it, commit `openapi.json` (the gate checks they match), add tests.

## Changing the hub's configuration

The data model, feeds and workflow are edited in EBX, then exported into the tree:
`python3 tools/export_config.py` (EBX_URL, EBX_USER, EBX_PASSWORD from the environment), review `git diff`, commit.
Feeds are referenced by label everywhere in `seed/`: keep the `RefHub:` prefix.

## Release

1. Update `docs/RELEASE-NOTES.md` and `pom.xml`'s version; commit.
2. `git tag v<version>` (the version comes from the tag).
3. `bash tools/package.sh` (refuses a modified tree; runs the whole gate) → `dist/`.
4. `gh release create v<version> dist/ebx-reference-data-<version>.zip dist/ebx-reference-data-<version>.zip.sha256 dist/ebx-reference-data-<version>.war --notes-file <the section of RELEASE-NOTES>`
