# Governance

From 1.2.0 the hub's master reference data changes only through an approved change request. Every reference table
(all of them except the data sources table) gets the same four actions, the same impact check and the same workflow.

## What a user sees

| Where | Button | What happens |
|---|---|---|
| Table view, top toolbar | **Request a new record** | Opens a change request to create a record |
| Table view, each row | pencil · link icons | Request a change · Where used |
| Record form, top toolbar | **Request a change**, **Retire**, **Request deletion**, **Where used** | Opens the change request page for that record |

The change request page shows the record (with its status) and **every record that refers to it**, in every dataset
and dataspace: table, field, count and an Open link per referring table. The requester gives a reason (at least five
characters) and sends the request.

- **Delete** is refused while anything refers to the record. The page lists the referring records and offers
  *Request retirement instead*. The same rule holds below the UI: a table trigger refuses the delete through the
  Data Services REST API, imports and scripts too (`Cannot delete Country FR: it is used by …`).
- **Retire** keeps the record and its references valid: it sets `lifecycle/status = Retired` and `lifecycle/validTo`
  to today. Fill `lifecycle/replacedBy` to name the successor. The lookup and validate APIs answer `active:false` and
  the successor for a retired code, and validate answers `valid:false` so new data stops using it.
- **Create** and **Edit** open the record in a private child dataspace (`RefDataCR-<process>`), so nobody sees the draft.

## The workflow (RefDataChangeRequest)

1. *Prepare* (script): creates the child dataspace, applies a retirement or a deletion there.
2. *Enter / make the change* (requester): EBX's own form, in the child dataspace.
3. *Validity check*: errors send the requester back to correct them; an untouched request ends without approval.
4. *Approve the change* (role `ReferenceDataSteward` or an administrator): EBX's compare view of the child against
   the master, filtered to the table. Reject needs a comment and returns the request. Four eyes: the requester cannot
   approve their own request, administrators included (`ebx.refdata.fourEyes=false` allows it on a one-person server).
5. *Publish*: merges the child into the master and closes it. A rejected or cancelled request closes the child; the
   master is untouched.

Every record gets a `lifecycle` group (status, validFrom, validTo, replacedBy, changeNote): the change note of the
merged request explains the change in the record's history.

## Lifecycle checks

A table trigger keeps every record's lifecycle consistent, on every channel: the end of validity is not before its
start, and `replacedBy` names another record of the same table that is not itself retired.

## Expiry

The EBX scheduler task *Reference data: retire expired records* (`ExpiryScheduledTask`, parameters dataspace, dataset,
dryRun) marks Retired every Active record whose `validTo` has passed, with a change note. Declare it in Administration ›
Scheduler with a daily cron and a steward as its user. On demand: `POST /v1/governance/expire?dryRun=false` (stewards;
a dry run by default lists what would be retired).

## The master lock

With `ebx.refdata.governance=enforced` (the default), only stewards, administrators, the refresh jobs and the merge of
an approved request write to the master dataspaces (`ReferenceData` by default). Everybody else works through change
requests. `open` turns the lock off (the delete guard and the buttons stay).

| JVM property | Default | Meaning |
|---|---|---|
| `ebx.refdata.governance` | `enforced` | `enforced` or `open` |
| `ebx.refdata.governance.masterDataspaces` | `ReferenceData` | comma-separated dataspaces under the lock |
| `ebx.refdata.stewardRole` | `ReferenceDataSteward` | role that approves and may edit the master directly |
| `ebx.refdata.deleteGuard` | `true` | `false` lets an administrator run a bulk clean-up without the where-used check |
| `ebx.refdata.fourEyes` | `true` | `false` lets a requester approve their own change request |

## Setting it up

The hub's Setup › *Install configuration* creates the steward role and imports and publishes the workflow. By hand:

```
POST /ebx-reference-data/rest/v1/governance/setup    (administrator; creates the role)
import seed/workflow-RefDataChangeRequest.json with the workflow modeling tools, publish as RefDataChangeRequest
```

Then add the approvers to the role `ReferenceDataSteward` in the EBX directory.
`GET /rest/v1/governance` reports the mode, the role, whether the workflow is published and whether you may approve.

## API and MCP

| Call | Tool | |
|---|---|---|
| `GET /v1/whereused/{table}/{key}` | `refdata_where_used` | referring records, grouped, with `deletable` |
| `POST /v1/changes` `{action, table, key?, reason}` | `refdata_request_change` | launches a request; answers the work item URL (409 for a delete of a used record) |
| `GET /v1/governance` | `refdata_governance` | |

## Data model maintenance

`tools/governance_xsd.py` adds the lifecycle group, the trigger, the toolbars and the lock to the data model; it is
idempotent and `tools/export_config.py` runs it after every export from the Data Model Assistant, so a model edited
there keeps its governance. `tools/test_local.sh` fails if the model lost it.
