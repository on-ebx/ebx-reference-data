# Third-party software and data shipped with ebx-reference-data

The war carries no Java library besides its own classes (it runs on a standard EBX `lib/`). The hub page
(`src/main/webapp/www/refhub/lib/`) ships these files, each under its own licence:

| File | Version | Project | Licence |
|---|---|---|---|
| `d3.min.js` | 7.9.2 | D3, https://d3js.org (Mike Bostock) | ISC |
| `d3-sankey.min.js` | 0.12.3 | https://github.com/d3/d3-sankey | ISC |
| `topojson-client.min.js` | 3.1.0 | https://github.com/topojson/topojson-client | ISC |
| `bwip-js-min.js` | 4.x | bwip-js, https://github.com/metafloor/bwip-js (Mark Warren), generated from Barcode Writer in Pure PostScript (Terry Burton) | MIT |
| `countries-50m.json` | 2.0 | world-atlas, https://github.com/topojson/world-atlas, from Natural Earth | ISC (data: public domain) |
| `regions/*.json` | — | Natural Earth 10m admin-1 states and provinces (via the geojson-places package), simplified with mapshaper | Public domain (Natural Earth) |
| `html-to-image.js` | 1.11.11 | https://github.com/bubkoo/html-to-image | MIT (development only: frame capture, not shipped in the release war) |
| `capture.js`, `capdrive.js` | — | this project | Apache 2.0 (development only, not shipped in the release war) |

`data/icd10-hierarchy.json` holds ICD-10-CM chapter and category titles from the CMS ICD-10-CM order files (US government
work). The `seed/` folder holds configuration and reference data exported from a hub (see README.md for the sources and their terms).

`seed/crosswalk.json` holds the French names of the ISO 3166-1 countries and ISO 4217 currencies from the Debian
iso-codes project (https://salsa.debian.org/iso-codes-team/iso-codes, read through pycountry), licensed LGPL-2.1-or-later;
the other crosswalk demo data (fictional applications, gender, marital status and document labels) is this project's.
