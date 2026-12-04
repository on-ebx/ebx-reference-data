#!/usr/bin/env bash
# Builds a release of the Reference Data Hub module into dist/ (git-ignored):
#   ebx-reference-data-<version>.war        the web application: deploy it next to ebx.war like any EBX module
#   ebx-reference-data-<version>.zip        the war (as ebx-reference-data.war), README, GUIDE, docs/ (operations, user guide, upgrade,
#                                           security, performance, release notes), openapi.json, LICENSE, NOTICE, THIRD-PARTY-NOTICES.md,
#                                           tools/install.sh, tools/smoke.sh, tools/bench.py, and SHA256SUMS of all of it
#   ebx-reference-data-<version>.zip.sha256
# A release is built ONLY from a clean, tagged-or-not commit (tools/version.sh release refuses a modified or untracked tree:
# REFDATA-VERSION-1), and only after the whole offline gate (tools/test_local.sh) passed. Nothing is deployed by this script.
# Usage: tools/package.sh       Environment: EBX_LIB_DIR (server lib/ folder), JAVA_HOME, REFDATA_VERSION (override, exported trees only)
set -euo pipefail
tools_dir="$(cd "$(dirname "$0")" && pwd)"
repo_dir="$(cd "$tools_dir/.." && pwd)"
module_dir="$repo_dir/ebx-reference-data"
dist_dir="$repo_dir/dist"

for c in zip unzip python3; do command -v "$c" >/dev/null 2>&1 || { echo "REFDATA-PACKAGE-1: package.sh needs $c." >&2; exit 2; }; done
if [[ "${EBX_SKIP_JAVA:-}" == "1" ]]; then
	echo "REFDATA-PACKAGE-2: EBX_SKIP_JAVA=1 skips the Java build and tests: a release needs the whole gate. Unset it." >&2
	exit 1
fi
[[ -f "$module_dir/src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd" ]] || { echo "REFDATA-PACKAGE-3: no data model (ReferenceDataHub.xsd): run tools/export_config.py first." >&2; exit 2; }

version="$(bash "$tools_dir/version.sh" release)"
commit="$(git -C "$repo_dir" rev-parse HEAD)"
name="ebx-reference-data-$version"

java_home="${JAVA_HOME:-}"
if [[ -z "$java_home" && -x /usr/libexec/java_home ]]; then java_home="$(/usr/libexec/java_home 2>/dev/null || true)"; fi
jar_bin="${java_home:+$java_home/bin/}jar"
sha256() { if command -v shasum >/dev/null 2>&1; then shasum -a 256 -- "$@"; else sha256sum -- "$@"; fi; }

work="$(mktemp -d "${TMPDIR:-/tmp}/refdata-package.XXXXXX")"
trap 'rm -rf "$work"' EXIT

printf '== offline gate (tools/test_local.sh)\n'
bash "$tools_dir/test_local.sh"

printf '== build %s (commit %s)\n' "$version" "${commit:0:10}"
bash "$module_dir/build.sh" "$work/classes"
grep -q "^version=$version\$" "$work/classes/com/on/ebx/refdata/version.properties" || { echo "REFDATA-PACKAGE-4: the build stamped another version than $version." >&2; exit 1; }

war="$work/war"
mkdir -p "$war/WEB-INF/classes" "$war/META-INF/licenses"
cp -R "$module_dir/src/main/webapp/." "$war/"
cp -R "$work/classes/." "$war/WEB-INF/classes/"
# development-only helpers of the hub page (frame capture for videos) are not shipped, nor the hook that loads them
rm -f "$war/www/refhub/lib/capture.js" "$war/www/refhub/lib/capdrive.js" "$war/www/refhub/lib/html-to-image.js"
python3 -I - "$war/www/refhub/index.html" <<'PY'
import re, sys
p = sys.argv[1]; s = open(p, encoding="utf-8").read()
s2 = re.sub(r'<script>if \(/\[\?&\]cap=1/.*?</script>\n?', '', s, count=1, flags=re.S)
open(p, "w", encoding="utf-8").write(s2)
PY
grep -q "capture.js" "$war/www/refhub/index.html" && { echo "REFDATA-PACKAGE-5: the capture hook is still in the shipped hub page." >&2; exit 1; }
find "$war" -name '.DS_Store' -delete
cp "$repo_dir/LICENSE" "$repo_dir/NOTICE" "$repo_dir/THIRD-PARTY-NOTICES.md" "$war/META-INF/licenses/"
if ls "$war/WEB-INF/lib"/*.jar >/dev/null 2>&1; then echo "REFDATA-PACKAGE-6: WEB-INF/lib holds jars: the module ships none." >&2; exit 1; fi
mkdir -p "$dist_dir"
war_file="$dist_dir/$name.war"
rm -f "$war_file"
(cd "$war" && "$jar_bin" cf "$war_file" .)

stage="$work/$name"
mkdir -p "$stage/docs" "$stage/tools"
cp "$war_file" "$stage/ebx-reference-data.war"
cp "$repo_dir/README.md" "$repo_dir/LICENSE" "$repo_dir/NOTICE" "$repo_dir/THIRD-PARTY-NOTICES.md" "$stage/"
[[ -f "$repo_dir/SECURITY.md" ]] && cp "$repo_dir/SECURITY.md" "$stage/"
cp "$module_dir/GUIDE.md" "$stage/" 2>/dev/null || true
cp "$module_dir/docs/"*.md "$stage/docs/"
cp "$module_dir/src/main/resources/com/on/ebx/refdata/openapi.json" "$stage/openapi.json"
cp "$tools_dir/install.sh" "$tools_dir/smoke.sh" "$tools_dir/bench.py" "$stage/tools/"
{
	printf 'version=%s\ncommit=%s\nbuilt=%s\n' "$version" "$commit" "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
	printf 'gate=tools/test_local.sh passed\n'
} > "$stage/BUILD-INFO.txt"
(cd "$stage" && find . -type f ! -name SHA256SUMS | sort | sed 's|^\./||' | while IFS= read -r f; do sha256 "$f"; done > SHA256SUMS)
rm -f "$dist_dir/$name.zip"
(cd "$work" && zip -qr -X "$dist_dir/$name.zip" "$name")
(cd "$dist_dir" && sha256 "$name.zip" > "$name.zip.sha256")
printf 'Release %s:\n  %s\n  %s\n  %s.sha256\n' "$version" "${war_file#$repo_dir/}" "dist/$name.zip" "dist/$name.zip"
