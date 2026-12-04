# Upgrade

## From 1.0.x to 1.1.0

1. Back up, or snapshot the `ReferenceData` dataspace.
2. Replace the war: `tools/install.sh war <tomcat>/webapps` (the previous war is kept as `.bak-<date>`). Tomcat redeploys it.
3. Run `tools/smoke.sh` against the server.

Nothing in your data changes: 1.1.0 has the same data model, dataset and perspective. It adds the REST API and the MCP
server, and the hub page's security fixes.

Behaviour changes:
- The hub page accepts only EBX identifiers in its `ds` and `dataset` URL parameters (letters, digits, `_ . -`). A link with
  another value opens the default `ReferenceData` / `ReferenceDataHub`.

FastTrack workspaces: the module moved one folder down (`ebx-reference-data/ebx-reference-data/`). Run
`tools/install.sh workspace` once: it updates the Tomcat context file (keeping the old one as `.bak`).

## General rules

- The module never changes an existing dataset or perspective at startup. When a release changes the data model, its
  release notes say so and the new model is published with the war (EBX applies it to the dataset; added fields start empty).
- Roll back by putting the previous war back (`.bak-<date>`) and restarting.
