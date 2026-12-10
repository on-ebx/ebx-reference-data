# Configuring the hub page

What the hub page shows is data in EBX, kept in five tables of the hub dataset (perspective: Setup › Hub configuration,
or the hub page: Setup › Hub configuration). Edit a record, then reload the page. No code, no restart, no redeploy.

These tables are configuration, not reference data: they are left out of the API's table list and of the change
requests, and in the master dataspace only reference data stewards and administrators can change them.

| Table | What it controls |
|---|---|
| Hub configuration: domains (`HubDomain`) | The domains that group the source tiles: filter chips, tile colour, the Setup list, the "reference domains" figure |
| Hub configuration: views (`HubView`) | Which tabs the page shows, their names and their order |
| Hub configuration: map layers (`MapLayer`) | The world map's "Colour by" options besides continents |
| Hub configuration: classification systems (`ClassificationSystem`) | The systems of the classification explorer |
| Hub configuration: classification levels (`ClassificationLevel`) | The levels of a system of shape *Levels* |

Each source (`ReferenceSource`) names its domain in its **Domain** field.

## Defaults and upgrades

The module ships a default configuration (`seed/config.json`). Setup › **Install configuration**, or Setup › Hub
configuration › **Add missing defaults**, adds the default records that are missing and never changes one that exists,
so your edits survive every upgrade. It also fills in the domain of a source that has none, and never replaces one.

To hide something, clear its **Shown** field rather than deleting it: a table left empty falls back to the defaults.

## Domains

`id`, `label`, `colour` (`#RRGGBB`), `order`, `Shown`. A source whose domain is hidden disappears from the tiles and the
figures, not from Setup. A source with no domain, or a domain that does not exist, is shown under *Other*.

Adding a domain: create the record, then set it as the **Domain** of its sources.

## Views (tabs)

One record per tab: `sources`, `map`, `cur` (currencies), `fx` (exchange rates), `lang`, `cls` (classifications),
`ls` (substances and products), `xw` (Reference Data Crosswalk, see CROSSWALK.md), `setup`. Change the label and order, or clear **Shown** to hide a tab. Setup is always
shown. A perspective item that opens a hidden view still opens it.

The charts of each view are part of the module: a new kind of view needs a new module version.

## Map layers

Colour the world map by a count per country of any table of the hub that has a country field.

| Field | Example |
|---|---|
| Label (the button) | Legal forms |
| Unit (what is counted, plural) | legal forms |
| Table | `LegalForm` |
| Country field (ISO 3166-1 alpha-2) | `country` |

## Classification systems

Three shapes cover what a classification usually looks like. **Dataspace** and **dataset** say where it is stored
(empty: the hub itself), so a classification you already keep in another EBX dataset can be shown without copying it.

**Levels**: one table per level (GICS: sector, industry group, industry, sub-industry). Add one *classification level*
per level, top first:

| Field | Meaning |
|---|---|
| Position | 1 for the top level |
| Level name | Shown in the tooltip and the side panel |
| Table | The level's table |
| Code field | Code of each node; several fields comma-separated: the first not empty |
| Name field | Name of each node |
| Parent field | The code of the parent node in the level above (empty for the top level) |
| Description field | Optional; several fields comma-separated are joined with "·" |
| Key field | Primary key used to open the record; empty: the code field |

The default *Geography* system (continent › country › subdivision, on the hub's own tables) is a working example.

**Parent and child**: one table with a parent column (GS1 GPC). Set on the system: table, code, name, parent and
description fields, and optionally a *level field* (e.g. `Type`) with its *level values* top first
(`Segment,Family,Class,Brick`). *Level names* (comma-separated) label the levels.

**Built in**: three views packaged with the module, whose data does not fit the two shapes: `ICD10CM` (chapters and
categories), `NUCC` (provider taxonomy), `NAICS_CHANGES` (NAICS concordances as a flow: *Level names* holds the two editions shown first, e.g. `2017,2022`;
with the dataset `NAICS_Crosswalk_2002_2022` any two editions from 2002 to 2022 can be compared, without it only 2007 → 2012).

A system whose dataspace, dataset or first table does not exist on the server is not offered, and the explorer lists it
as *not installed*. The defaults include GICS, NAICS, GS1 GPC and NUCC, which are separate datasets: on a server without
them they are listed as not installed until you load them or clear **Shown**.

Field names are checked (letters, digits, `_ . -`); a system with an invalid field is not offered.
