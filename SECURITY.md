# Security

## Reporting a vulnerability

Do not open a public issue. Write to the maintainers of the ON EBX accelerators through your ON EBX contact, with the
version (`GET /ebx-reference-data/rest/v1/status`), the steps to reproduce and the impact you see. You get an answer
within five working days.

## Security model

- **Authentication** is EBX's: every REST and MCP call goes through the EBX REST Toolkit (Basic, bearer token or the
  EBX session cookie). There is no anonymous route, not even the OpenAPI document.
- **Authorization** is EBX's too. Reads run with the caller's session on the `ReferenceData` dataspace: dataspace,
  dataset, table, record and field permissions all apply (a hidden field is left out of the answer, a hidden record is
  not found). A refresh needs write access to the source's target table; a dry run needs read access.
- **Refresh jobs** run the connector accelerator's feed through its in-JVM bridge with the caller's own `Session`
  object: no password or token is copied, stored or forwarded. Jobs are visible to their owner and to administrators.
- **The module stores no secret.** Connector credentials stay in the connector accelerator; Setup matches connectors
  by label and never reads or writes their secrets.
- **Outbound calls** are made by the connector accelerator (and its egress policy), not by this module. The hub page's
  browser calls go to the EBX server, to `clinicaltables.nlm.nih.gov` (paging plan of ICD-10-CM and UCUM, public data)
  and loads structure images from `pubchem.ncbi.nlm.nih.gov`; its Content-Security-Policy allows nothing else.

## Governance controls (1.2.0)

- Master lock: with `ebx.refdata.governance=enforced`, a table trigger refuses creates, changes and deletes in the
  master dataspaces unless the session is a steward or administrator, a refresh job, or the merge of an approved request.
  It runs below every channel (UI, Data Services, imports, scripts).
- Delete guard: a delete of a record that other records refer to is refused, whatever the channel and the user.
- Change requests run with the requester's permissions in a child dataspace that copies the master's permissions;
  approval is restricted to the steward role and administrators; the governance buttons are disabled inside a change
  request dataspace. `POST /v1/changes` has the CSRF guard of every state-changing call and a 16 KB body limit.
- Not yet tested with a second, non-steward account on the reference server: test the lock with a plain user after setup.

## What 1.1.0 was tested against

Review of the code and a penetration test on EBX 6.3 (December 2026). Results:

| Test | Result |
|---|---|
| Every REST route and the MCP endpoint without credentials | 401 |
| Cross-site POST (foreign `Origin`, with or without `Authorization` / `X-Requested-With`), `Origin: null` | 403 (unit-tested, 14 cases) |
| XPath injection through search text, keys, cursors and codes (quotes of both kinds, `]`, `|`, functions) | refused (400) or matched literally |
| Oversized input: search > 100 chars, `limit` 100000 or negative, 5,000-char codes, 20,000-char GS1 data, 300 KB MCP body, 5,000-deep JSON, MCP batch of 25 | 400 / 413 / clamped / JSON-RPC error, never 500 |
| Path traversal in table, source and job ids (`../`, encoded slashes) | 400 (identifier patterns; Tomcat refuses encoded slashes) |
| Stale or forged paging cursor | 400 |
| Error answers | generic message; the stack trace goes to the EBX log only |
| Response headers | `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Content-Security-Policy: default-src 'none'` |
| MCP: unknown tool or method, wrong `jsonrpc`, arguments of the wrong type, missing arguments | JSON-RPC error or tool error |
| MCP: real refresh without `confirm: true` | refused |
| Hub page: values of the data and of the URL in the markup (stored XSS by a data steward, reflected XSS by link) | escaped (static check in `tools/test_local.sh`) |
| Hub page: eval, `new Function`, foreign script hosts | none; forbidden by its CSP |
| Secrets or default credentials in the repository | none (checked by `tools/test_local.sh`) |

Not covered by an automated test here: a second account without access (run `tools/smoke.sh` with `EBX_AUTH_NOROLE`
on your server), and your reverse proxy.

## Hardening checklist for operators

1. Serve EBX over HTTPS only; Basic credentials are sent with every API call.
2. Prefer bearer tokens or SSO for programs and AI agents, with an account whose EBX permissions are limited to what
   it needs (read-only on `ReferenceData` for lookups).
3. Behind a reverse proxy, keep the `Host` header or set `X-Forwarded-Host`, or list the public origin in
   `-Debx.refdata.allowedOrigins=https://ebx.example.com` so the CSRF guard recognises same-origin browser calls.
4. Turn off Tomcat's error details: `<Valve className="org.apache.catalina.valves.ErrorReportValve" showReport="false" showServerInfo="false"/>`
   in `server.xml` (Tomcat answers malformed requests itself, before the module runs).
5. The MCP endpoint can be switched off with `-Debx.refdata.mcp=false`.
6. Restrict who may write the `ReferenceData` dataspace: those accounts can refresh sources from their publishers.
