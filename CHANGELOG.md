# Changelog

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
