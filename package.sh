#!/usr/bin/env bash
# Builds the release: dist/ebx-reference-data-<version>.war (deploy it next to ebx.war like any EBX add-on),
# and dist/ebx-reference-data-<version>-ebx<ebx version>.zip with the war, the README, the guide and a SHA-256 file.
# Usage: ./package.sh [ebx-version]      e.g. ./package.sh 6.3
set -euo pipefail

module_dir="$(cd "$(dirname "$0")" && pwd)"
version="$(cat "$module_dir/VERSION")"
ebx_version="${1:-6.3}"
stage="$(mktemp -d)"
trap 'rm -rf "$stage"' EXIT

if [[ ! -f "$module_dir/src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd" ]]; then
	echo "REFDATA-PACKAGE-1: no data model (WEB-INF/ebx/schemas/ReferenceDataHub.xsd): run tools/export_config.py first" >&2
	exit 2
fi
"$module_dir/build.sh" "$stage/classes"

war="$stage/war"
mkdir -p "$war"
cp -R "$module_dir/src/main/webapp/." "$war/"
mkdir -p "$war/WEB-INF/classes"
cp -R "$stage/classes/." "$war/WEB-INF/classes/"
# development-only helpers of the hub page (frame capture for videos) are not shipped
rm -f "$war/www/refhub/lib/capture.js" "$war/www/refhub/lib/capdrive.js" "$war/www/refhub/lib/html-to-image.js"

java_home="${JAVA_HOME:-}"
if [[ -z "$java_home" && -x /usr/libexec/java_home ]]; then java_home="$(/usr/libexec/java_home 2>/dev/null || true)"; fi
jar_bin="${java_home:+$java_home/bin/}jar"

mkdir -p "$module_dir/dist"
war_file="$module_dir/dist/ebx-reference-data-$version.war"
rm -f "$war_file"
(cd "$war" && "$jar_bin" cf "$war_file" .)

zip_name="ebx-reference-data-$version-ebx$ebx_version"
mkdir -p "$stage/$zip_name"
cp "$war_file" "$stage/$zip_name/ebx-reference-data.war"
cp "$module_dir/README.md" "$module_dir/CHANGELOG.md" "$stage/$zip_name/"
(cd "$stage" && rm -f "$module_dir/dist/$zip_name.zip" && "$jar_bin" cfM "$module_dir/dist/$zip_name.zip" "$zip_name")
(cd "$module_dir/dist" && shasum -a 256 "$zip_name.zip" > "$zip_name.zip.sha256" 2>/dev/null || sha256sum "$zip_name.zip" > "$zip_name.zip.sha256")
printf 'Release: dist/%s.zip (+ .sha256) and dist/%s\n' "$zip_name" "$(basename "$war_file")"
