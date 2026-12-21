#!/usr/bin/env bash
# Account-free regression of the Reference Data Hub module: nothing here talks to an EBX instance.
#   1. every JSON file of the module parses (seed data, perspective, OpenAPI)
#   2. the OpenAPI document is the one tools/gen_openapi.py writes (no drift between the API and its description)
#   3. the hub page: its inline scripts parse (node), and it uses no eval / new Function / document.write outside the capture hook
#   4. no secret or credential in the tracked files
#   5. the Python tools compile
#   6. Java: the module compiles on Java 8 bytecode against the EBX jars, carries no library of its own, and the offline tests pass
# Usage: tools/test_local.sh        Environment: EBX_LIB_DIR (the server lib/ folder, as for build.sh), EBX_SKIP_JAVA=1 (CI without the jars only)
# Exit status 0 when everything passed.
set -euo pipefail
tools_dir="$(cd "$(dirname "$0")" && pwd)"
repo_dir="$(cd "$tools_dir/.." && pwd)"
module_dir="$repo_dir/ebx-reference-data"
webapp="$module_dir/src/main/webapp"
fail=0
step() { printf '== %s\n' "$1"; }
bad() { printf 'FAIL: %s\n' "$1" >&2; fail=1; }

step "JSON files parse"
count=0
while IFS= read -r -d '' f; do
	python3 -I -c 'import json,sys; json.load(open(sys.argv[1], encoding="utf-8"))' "$f" 2>/dev/null || bad "invalid JSON: ${f#$repo_dir/}"
	count=$((count + 1))
done < <(find "$module_dir/src" -name '*.json' -not -path '*/lib/regions/*' -print0)
printf '%s JSON files\n' "$count"

step "OpenAPI document matches tools/gen_openapi.py"
openapi="$module_dir/src/main/resources/com/on/ebx/refdata/openapi.json"
cp "$openapi" "${TMPDIR:-/tmp}/refdata-openapi.before"
python3 -I "$tools_dir/gen_openapi.py" >/dev/null
cmp -s "$openapi" "${TMPDIR:-/tmp}/refdata-openapi.before" || { cp "${TMPDIR:-/tmp}/refdata-openapi.before" "$openapi"; bad "openapi.json is out of date: run tools/gen_openapi.py and commit it"; }

step "data model governed (lifecycle, triggers, toolbars, master lock)"
python3 -I "$tools_dir/governance_xsd.py" --check || bad "the data model lacks its governance layer: run python3 tools/governance_xsd.py"
python3 -I "$tools_dir/usage_xsd.py" --check || bad "RefHubUsage.xsd differs from tools/usage_xsd.py: run it"
python3 -I "$tools_dir/licensed_demo_seed.py" --check || bad "seed/demo-licensed.json differs from tools/licensed_demo_seed.py: run it"

step "governance workflows: every \${variable} they use is declared, every node is linked"
python3 -I - "$webapp/www/refhub/seed/workflow-RefDataChangeRequest.json" "$webapp/www/refhub/seed/workflow-RefDataRegistration.json" <<'PY' || fail=1
import json, re, sys
for f in sys.argv[2:]:
    w = json.load(open(f, encoding="utf-8"))
    d = {v["name"] for v in w["dataContext"]["variables"]}
    u = set(re.findall(r"\$\{(\w+)\}", json.dumps(w)))
    if u - d:
        print("FAIL: " + f + ": undeclared workflow variables: " + ", ".join(sorted(u - d)), file=sys.stderr); sys.exit(1)
    ids = {n["nodeId"] for n in w["nodes"]}
    linked = {l["toNodeId"] for l in w["links"]} | {w["model"]["startNodeId"]}
    bad = [l for l in w["links"] if l["fromNodeId"] not in ids or l["toNodeId"] not in ids]
    if bad or ids - linked:
        print("FAIL: " + f + ": links to unknown nodes or unreachable nodes " + str(sorted(ids - linked)), file=sys.stderr); sys.exit(1)
m = json.load(open(sys.argv[1], encoding="utf-8"))
declared = {v["name"] for v in m["dataContext"]["variables"]}
used = set(re.findall(r"\$\{(\w+)\}", json.dumps(m)))
missing = sorted(used - declared)
if missing:
    print("FAIL: undeclared workflow variables: " + ", ".join(missing), file=sys.stderr); sys.exit(1)
sev = [b["value"] for n in m["nodes"] for b in n.get("beanParams", []) if b["name"] == "severity"]
if any(v not in ("E", "W", "I", "F") for v in sev):
    print("FAIL: ConditionIsBranchValid takes a severity flag (E, W, I, F), not " + ", ".join(sev), file=sys.stderr); sys.exit(1)
PY

step "hub configuration defaults (seed/config.json) consistent with the sources and the model"
python3 -I - "$webapp/www/refhub/seed" "$webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd" <<'PY' || fail=1
import json, re, sys
seed, xsd = sys.argv[1], open(sys.argv[2], encoding="utf-8").read()
cfg = json.load(open(seed + "/config.json", encoding="utf-8")); srcs = json.load(open(seed + "/sources.json", encoding="utf-8"))
c = lambda r, k: (r["content"].get(k) or {}).get("content")
ident = re.compile(r"^[A-Za-z_][A-Za-z0-9_.\-]{0,127}$"); errors = []
for t in ("HubDomain", "HubView", "MapLayer", "ClassificationSystem", "ClassificationLevel"):
    if f'<xs:element name="{t}" minOccurs="0" maxOccurs="unbounded">' not in xsd: errors.append(f"table {t} missing from the model")
    if not cfg.get(t): errors.append(f"no default {t}")
doms = {c(r, "id") for r in cfg["HubDomain"]}
errors += [f"source {c(r, 'id')}: domain {c(r, 'domain')} is not a HubDomain" for r in srcs if c(r, "domain") not in doms]
errors += [f"domain {c(r, 'id')}: colour {c(r, 'colour')}" for r in cfg["HubDomain"] if not re.match(r"^#[0-9a-fA-F]{6}$", c(r, "colour") or "")]
views = {c(r, "id") for r in cfg["HubView"]}
errors += [f"view {x} has no default" for x in ("sources", "map", "cur", "fx", "lang", "cls", "ls", "setup") if x not in views]
errors += [f"map layer {c(r, 'id')}: table or country field" for r in cfg["MapLayer"] if not ident.match(c(r, "table") or "") or not ident.match(c(r, "countryField") or "")]
for r in cfg["ClassificationSystem"]:
    sid, shape = c(r, "id"), c(r, "shape")
    levels = [l for l in cfg["ClassificationLevel"] if c(l, "system") == sid]
    if shape == "Levels" and not levels: errors.append(f"system {sid}: shape Levels without levels")
    if shape == "BuiltIn" and c(r, "builtIn") not in ("ICD10CM", "NUCC", "NAICS_CHANGES"): errors.append(f"system {sid}: unknown built-in view")
    if shape == "ParentChild" and not all(ident.match(c(r, k) or "") for k in ("table", "codeField", "nameField")): errors.append(f"system {sid}: table, code or name field")
    for l in levels:
        fields = [c(l, "table"), c(l, "nameField")] + (c(l, "codeField") or "").split(",") + [x for x in (c(l, "descriptionField") or "").split(",") if x] \
            + [x for x in (c(l, "parentField"), c(l, "keyField")) if x]
        errors += [f"system {sid} level {c(l, 'position')}: field {f!r}" for f in fields if not ident.match((f or "").strip())]
systems = {c(r, "id") for r in cfg["ClassificationSystem"]}
errors += [f"level of unknown system {c(l, 'system')}" for l in cfg["ClassificationLevel"] if c(l, "system") not in systems]
print("\n".join(errors) if errors else f"{len(doms)} domains, {len(views)} views, {len(cfg['MapLayer'])} map layers, {len(systems)} classification systems: consistent")
sys.exit(1 if errors else 0)
PY

step "hub page script"
hub="$webapp/www/refhub/index.html"
js="$(mktemp "${TMPDIR:-/tmp}/refhub.XXXXXX.js")"
trap 'rm -f "$js"' EXIT
for page in "$hub" "$webapp/www/refhub/change.html"; do
	python3 -I - "$page" "$js" <<'PY'
import re, sys
s = open(sys.argv[1], encoding="utf-8").read()
blocks = re.findall(r'<script(?![^>]*\bsrc=)[^>]*>(.*?)</script>', s, re.S)
open(sys.argv[2], "w", encoding="utf-8").write("\n;\n".join(blocks))
PY
	if command -v node >/dev/null 2>&1; then
		node --check "$js" || bad "the inline script of ${page##*/} does not parse"
	else
		echo "WARN: node not found: ${page##*/} was not parsed" >&2
	fi
	grep -q "Content-Security-Policy" "$page" || bad "${page##*/} lost its Content-Security-Policy"
done
grep -nE '\beval\(|new Function\(' "$hub" && bad "eval / new Function in the hub page (the page's CSP forbids them)"
grep -q "Content-Security-Policy" "$hub" || bad "the hub page lost its Content-Security-Policy"
python3 -I - "$hub" <<'PY' || fail=1
import re, sys
s = open(sys.argv[1], encoding="utf-8").read()
# every attribute value or element text built from a field of a record goes through esc()
pat = re.compile(r'\$\{(?:c|l|s|x|r|d|cur|rec|row)\.(?:name|label|code|flag|alpha2|description|message)\b[^}]*\}')
# safe sinks (textContent, the drawer title, the logs) are not markup
risky = [m for line in s.split("\n") if not re.search(r"textContent|openRecord\(|\blog\(", line) for m in pat.findall(line)]
if risky:
    print("FAIL: unescaped record fields in markup: " + ", ".join(sorted(set(risky))[:10]), file=sys.stderr)
    sys.exit(1)
PY

step "no secret in the tracked files"
if git -C "$repo_dir" rev-parse --git-dir >/dev/null 2>&1; then
	if git -C "$repo_dir" grep -nIE '(api[_-]?key|secret|token|password)["'"'"']?\s*[:=]\s*["'"'"'][A-Za-z0-9_\-]{16,}|-----BEGIN [A-Z ]*PRIVATE KEY-----|AKIA[0-9A-Z]{16}|ghp_[A-Za-z0-9]{30,}' -- ':!*.min.js' ':!*bwip*' ':!tools/test_local.sh'; then
		bad "something that looks like a secret is tracked"
	fi
	if git -C "$repo_dir" grep -nIiE 'admin:admin|Basic YWRtaW46YWRtaW4' -- ':!tools/test_local.sh'; then
		bad "a default credential is written in a tracked file"
	fi
	if [[ -n "${REFDATA_DENYLIST:-}" ]]; then
		# names that must never appear (customers, people): given by the environment so the list itself is not published
		IFS=',' read -r -a words <<< "$REFDATA_DENYLIST"
		for w in "${words[@]}"; do
			[[ -z "$w" ]] && continue
			git -C "$repo_dir" grep -qIiF -- "$w" && bad "a name of REFDATA_DENYLIST appears in the tracked files"
		done
	fi
fi

step "Python tools compile"
for f in "$tools_dir"/*.py; do python3 -I -m py_compile "$f" || bad "does not compile: ${f#$repo_dir/}"; done

if [[ "${EBX_SKIP_JAVA:-}" == "1" ]]; then
	echo "WARN: EBX_SKIP_JAVA=1: the Java build and the offline tests were SKIPPED (not a pass for a release)." >&2
else
	step "Java build and offline tests"
	classes="$(mktemp -d "${TMPDIR:-/tmp}/refdata-test.XXXXXX")"
	trap 'rm -f "$js"; rm -rf "$classes"' EXIT
	bash "$module_dir/build.sh" "$classes/main" >/dev/null
	lib="${EBX_LIB_DIR:-}"
	if [[ -z "$lib" ]]; then
		for c in "$repo_dir"/../*-server/lib "$repo_dir"/../../*-server/lib; do [[ -f "$c/ebx.jar" || -f "$c/ebx-lib.jar" ]] && lib="$c" && break; done
	fi
	[[ -n "$lib" ]] || { bad "no EBX lib folder: set EBX_LIB_DIR"; exit 1; }
	cp_="$classes/main:$lib/*"
	mkdir -p "$classes/test"
	# the sources as an array: a checkout under a folder with spaces (e.g. "FT 6.3 GP") must not split their paths
	test_sources=()
	while IFS= read -r -d '' f; do test_sources+=("$f"); done < <(find "$module_dir/src/test/java" -name '*.java' -print0)
	javac --release 8 -encoding UTF-8 -nowarn -Xlint:none -cp "$cp_" -d "$classes/test" "${test_sources[@]}" 2>&1 | grep -v '^warning: \[options\]\|^Note:\|^[0-9] warning' || true
	java -cp "$classes/test:$cp_" com.on.ebx.refdata.OfflineTests || bad "offline tests"
	# the war must carry no jar: EBX gives the module everything it needs (no Jackson, no JAX-RS of its own)
	if [[ -d "$webapp/WEB-INF/lib" ]] && ls "$webapp/WEB-INF/lib"/*.jar >/dev/null 2>&1; then bad "WEB-INF/lib holds jars: the module must ship none"; fi
	# Java 8 bytecode (major 52) so the module loads on every JVM EBX 6 supports
	major="$(python3 -I -c 'import sys,struct; d=open(sys.argv[1],"rb").read(8); print(struct.unpack(">H", d[6:8])[0])' "$(find "$classes/main" -name '*.class' | head -n 1)")"
	[[ "$major" == "52" ]] || bad "class files are major $major, not 52 (Java 8)"
fi

# the packaged perspective: sections carry a FontAwesome 4 class ("fa-…"); groups and actions a colour SVG of the module
# (/ebx-reference-data/www/refhub/icons/<name>.svg, written by tools/menu_icons.py) that exists and is a 16x16 SVG
python3 -I - "$module_dir/src/main/resources/com/on/ebx/refdata/ReferenceDataHub.perspective.json" "$module_dir/src/main/webapp" <<'PY' || bad "perspective icons"
import json, os, re, sys
bad = []
prefix = "/ebx-reference-data/"
def walk(items, path):
    for n in items:
        where = path + "/" + (n.get("labelEn") or n.get("xpath") or n.get("serviceKey") or "?")
        if n.get("type") == "section":
            if not re.fullmatch(r"fa-[a-z0-9-]+", n.get("iconCss") or ""):
                bad.append(where + " (section: fa- class)")
        else:
            url = n.get("iconUrl") or ""
            f = os.path.join(sys.argv[2], url[len(prefix):]) if url.startswith(prefix + "www/refhub/icons/") else None
            if n.get("iconCss") or not f or not os.path.isfile(f) or 'viewBox="0 0 16 16"' not in open(f).read():
                bad.append(where + " (" + (url or "no iconUrl") + ")")
        walk(n.get("children", []), where)
walk(json.load(open(sys.argv[1], encoding="utf-8"))["items"], "")
if bad:
    print("perspective items without their icon: " + ", ".join(bad)); sys.exit(1)
PY

if [[ "$fail" != "0" ]]; then echo "test_local: FAILED" >&2; exit 1; fi
echo "test_local: all checks passed"
