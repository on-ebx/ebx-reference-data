#!/usr/bin/env bash
# Post-install smoke test of the Reference Data Hub module. Read requests only, plus a refresh DRY RUN (reads the source,
# writes nothing) and a refused cross-site POST.
# Usage: tools/smoke.sh <base-url>          e.g. tools/smoke.sh https://ebx.example.com
# Environment:
#   EBX_AUTH         user:password of an EBX account that may read the ReferenceDataHub dataset. REQUIRED.
#   EBX_AUTH_NOROLE  user:password of an account WITHOUT access to the dataset (optional): it must be refused (403) on data routes.
#   EXPECT_VERSION   when set, /rest/v1/status must report exactly this version; a "-dirty" version is then a FAIL.
#   SMOKE_REFRESH=0  skip the refresh dry run (it calls the publisher of the Continents source over the internet).
# Credentials never go on a command line or in the output: curl reads them from a private temporary file, removed at exit.
# Exit status: 0 all checks passed, 1 at least one FAIL, 2 usage.
set -euo pipefail
base="${1:-}"
[[ -n "$base" ]] || { sed -n 2,12p "$0"; exit 2; }
base="${base%/}"
case "$base" in http://*|https://*) ;; *) echo "the base URL must start with http:// or https://" >&2; exit 2 ;; esac
[[ -n "${EBX_AUTH:-}" ]] || { echo "set EBX_AUTH=user:password (it is read from the environment, never echoed)" >&2; exit 2; }
command -v curl >/dev/null && command -v python3 >/dev/null || { echo "smoke.sh needs curl and python3" >&2; exit 2; }

umask 077
# one private folder for the body and the credential files, removed as a whole at exit (rc_for runs in a subshell,
# so a list of files kept in a variable there would never reach the trap)
private="$(mktemp -d "${TMPDIR:-/tmp}/refdata-smoke.XXXXXX")"
trap 'rm -rf "$private"' EXIT
body="$private/body"
rc_for() {
	local f escaped
	f="$(mktemp "$private/rc.XXXXXX")"
	escaped="${1//\\/\\\\}"; escaped="${escaped//\"/\\\"}"
	printf 'user = "%s"\n' "$escaped" > "$f"
	printf '%s' "$f"
}
admin_rc="$(rc_for "$EBX_AUTH")"
api="$base/ebx-reference-data/rest"
pass=0; fails=0
ok() { printf 'PASS  %s\n' "$1"; pass=$((pass + 1)); }
ko() { printf 'FAIL  %s\n' "$1"; fails=$((fails + 1)); }
# req <rc|-> <method> <path> [extra curl args...] -> prints the status, body in $body
req() {
	local rc="$1" method="$2" path="$3"; shift 3
	local auth=()
	[[ "$rc" != "-" ]] && auth=(--config "$rc")
	curl -s -o "$body" -w '%{http_code}' -X "$method" "${auth[@]}" -H 'Accept: application/json' "$@" "$api$path" || echo 000
}
json() { python3 -I -c "import json,sys; d=json.load(open(sys.argv[1])); print(eval(sys.argv[2], {'d': d}))" "$body" "$1" 2>/dev/null || echo "?"; }

s="$(req "$admin_rc" GET /v1/status)"
if [[ "$s" == 200 ]]; then
	v="$(json "d.get('version')")"; installed="$(json "all(d['installation'].values())")"
	ok "status 200, version $v"
	[[ "$installed" == "True" ]] && ok "hub installed" || ko "hub not installed (status says installed=$installed)"
	if [[ -n "${EXPECT_VERSION:-}" ]]; then [[ "$v" == "$EXPECT_VERSION" ]] && ok "version is $EXPECT_VERSION" || ko "version $v, expected $EXPECT_VERSION"; fi
	[[ "$v" == *-dirty ]] && { if [[ -n "${EXPECT_VERSION:-}" ]]; then ko "installed from a modified tree ($v)"; else echo "WARN  installed from a modified tree ($v): fine for development, not for production"; fi; }
else ko "status: HTTP $s"; fi

s="$(req - GET /v1/status)"; [[ "$s" == 401 ]] && ok "anonymous call refused (401)" || ko "anonymous call answered HTTP $s"
s="$(req "$admin_rc" GET /v1/sources)"; [[ "$s" == 200 && "$(json 'len(d)>0')" == True ]] && ok "sources listed ($(json 'len(d)'))" || ko "sources: HTTP $s"
s="$(req "$admin_rc" GET /v1/tables)"; [[ "$s" == 200 ]] && ok "tables listed ($(json 'len(d)'))" || ko "tables: HTTP $s"
s="$(req "$admin_rc" GET /v1/lookup/country/FRA)"; [[ "$s" == 200 && "$(json "d['record']['_key']")" == FR ]] && ok "lookup country FRA -> FR" || ko "lookup country: HTTP $s"
s="$(req "$admin_rc" GET '/v1/validate/lei?value=5493001KJTIIGC8Y1R12')"; [[ "$s" == 200 && "$(json "d['wellFormed']")" == True ]] && ok "LEI check digits" || ko "validate lei: HTTP $s"
s="$(req "$admin_rc" GET '/v1/tables/Country/records?limit=5')"; [[ "$s" == 200 && "$(json "len(d['records'])")" == 5 ]] && ok "paged records" || ko "records: HTTP $s"
s="$(req "$admin_rc" GET '/v1/tables/Country/records?q=%27%22%5D')"; [[ "$s" == 400 ]] && ok "hostile search refused (400)" || ko "hostile search answered HTTP $s"
s="$(req "$admin_rc" GET /v1/openapi.json)"; [[ "$s" == 200 && "$(json "d['openapi'][:2]")" == "3." ]] && ok "OpenAPI document" || ko "openapi: HTTP $s"
s="$(req "$admin_rc" POST /v1/sources/CONTINENTS/refresh?dryRun=true -H 'Origin: https://attacker.example')"; [[ "$s" == 403 ]] && ok "cross-site POST refused (403)" || ko "cross-site POST answered HTTP $s"

# MCP
s="$(req "$admin_rc" POST /mcp -H 'Content-Type: application/json' --data '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"smoke","version":"1"}}}')"
[[ "$s" == 200 && "$(json "d['result']['serverInfo']['name']")" == ebx-reference-data ]] && ok "MCP initialize" || ko "MCP initialize: HTTP $s"
s="$(req "$admin_rc" POST /mcp -H 'Content-Type: application/json' --data '{"jsonrpc":"2.0","id":2,"method":"tools/list"}')"
[[ "$s" == 200 && "$(json "len(d['result']['tools'])")" -ge 10 ]] 2>/dev/null && ok "MCP tools/list ($(json "len(d['result']['tools'])") tools)" || ko "MCP tools/list: HTTP $s"
s="$(req "$admin_rc" POST /mcp -H 'Content-Type: application/json' --data '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"refdata_refresh_source","arguments":{"id":"CONTINENTS","dryRun":false}}}')"
[[ "$s" == 200 && "$(json "d['result']['isError']")" == True ]] && ok "MCP real refresh without confirm refused" || ko "MCP refresh guard: HTTP $s"

if [[ "${SMOKE_REFRESH:-1}" != "0" ]]; then
	s="$(req "$admin_rc" POST '/v1/sources/CONTINENTS/refresh?dryRun=true' -H 'X-Requested-With: smoke')"
	if [[ "$s" == 202 ]]; then
		job="$(json "d['jobId']")"; st="QUEUED"
		for _ in $(seq 1 60); do sleep 1; req "$admin_rc" GET "/v1/jobs/$job" >/dev/null; st="$(json "d['status']")"; [[ "$st" == QUEUED || "$st" == RUNNING ]] || break; done
		[[ "$st" == OK ]] && ok "refresh dry run of CONTINENTS: OK ($(json "d['counts'].get('count')") read)" || ko "refresh dry run ended $st: $(json "d.get('errors')")"
	else ko "refresh dry run: HTTP $s ($(json "d.get('error')"))"; fi
fi

if [[ -n "${EBX_AUTH_NOROLE:-}" ]]; then
	norole_rc="$(rc_for "$EBX_AUTH_NOROLE")"
	s="$(req "$norole_rc" GET /v1/tables/Country/records)"; [[ "$s" == 403 || "$s" == 404 ]] && ok "account without access refused ($s)" || ko "account without access got HTTP $s"
	s="$(req "$norole_rc" POST '/v1/sources/CONTINENTS/refresh' -H 'X-Requested-With: smoke')"; [[ "$s" == 403 || "$s" == 404 ]] && ok "account without access cannot refresh ($s)" || ko "account without access refresh: HTTP $s"
fi

printf '\n%s passed, %s failed\n' "$pass" "$fails"
[[ "$fails" == 0 ]]
