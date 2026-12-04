# Release notes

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
- `tools/install.sh` (war into a standard EBX, or a FastTrack workspace), `tools/smoke.sh` (post-install check),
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

- Fix: the module no longer needs Jackson. 1.0.0 read its perspective definition with Jackson, which a standard ON EBX
  `lib/` does not have (only the FastTrack workspace does): on such a server the module failed at startup. The file is
  now read by a small built-in reader (`MiniJson`), and the war carries no Java library.
- Licence: Apache License 2.0 (`LICENSE`, `NOTICE`), and `THIRD-PARTY-NOTICES.md` for the JavaScript libraries and map data
  of the hub page.

## 1.0.0 — 2026-12-03

First packaged release of the Reference Data Hub, until now built by hand on the FT 6.3 GP workspace.

- Module `ebx-reference-data` with its own data model, dataset services for every hub view and a Seed service.
- Startup installers: ReferenceData dataspace, ReferenceDataHub dataset and the Reference Data Hub perspective,
  each created only when absent.
- Setup (Seed reference data): installs the connector configuration by label, the data sources, the digital-asset
  drives, the refresh workflow (through MCP), loads the static reference data, and seeds the selected domains in
  dependency order with a dry run first.
- Hub page: feeds resolved from the data sources instead of fixed ids; dataspace and dataset passed by the service;
  substances and products explorer; GS1 identifiers derived for packages.
- `tools/export_config.py` exports a live hub into the source tree.
