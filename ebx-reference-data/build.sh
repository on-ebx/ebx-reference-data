#!/usr/bin/env bash
# Compiles the module into target/classes with the jars of an EBX server lib/ folder only (no Maven needed;
# pom.xml gives the same classes with `mvn package` when the EBX jars are in your Maven repository).
# Usage: ./build.sh            -> compiles into target/classes (the folder Tomcat serves in development)
#        ./build.sh /tmp/out   -> compiles elsewhere (safe while Tomcat runs)
# EBX_LIB_DIR: the server lib/ folder (default: the FastTrack workspace one, ../../ebx-ps-fasttrack-server/lib, then ../ebx-ps-fasttrack-server/lib).
# It must hold ebx-lib.jar (FastTrack's name) or ebx.jar (the standard distribution's; same jar). The module needs no other library.
# Writes com/on/ebx/refdata/version.properties: version, commit and build time from ../tools/version.sh (git),
# or REFDATA_VERSION / "unknown" when the module was copied without its repository.
set -euo pipefail

module_dir="$(cd "$(dirname "$0")" && pwd)"
if [[ -n "${EBX_LIB_DIR:-}" ]]; then
	server_lib="$EBX_LIB_DIR"
elif [[ -d "$module_dir/../../ebx-ps-fasttrack-server/lib" ]]; then
	server_lib="$module_dir/../../ebx-ps-fasttrack-server/lib"
else
	server_lib="$module_dir/../ebx-ps-fasttrack-server/lib"
fi
out="${1:-$module_dir/target/classes}"

if [[ ! -f "$server_lib/ebx-lib.jar" && ! -f "$server_lib/ebx.jar" ]]; then
	printf 'REFDATA-BUILD-1: no ebx-lib.jar or ebx.jar under %s (set EBX_LIB_DIR to the server lib/ folder)\n' "$server_lib" >&2
	exit 2
fi
case "$out" in
	""|"/"|"$HOME"|"$HOME/") echo "REFDATA-BUILD-2: refusing to empty '$out'" >&2; exit 2 ;;
esac

java_home="${JAVA_HOME:-}"
if [[ -z "$java_home" && -x /usr/libexec/java_home ]]; then
	java_home="$(/usr/libexec/java_home 2>/dev/null || true)"
fi
javac_bin="${java_home:+$java_home/bin/}javac"

sources=()
while IFS= read -r file; do sources+=("$file"); done < <(find "$module_dir/src/main/java" -name '*.java' -type f -print)

mkdir -p "$out"
find "$out" -mindepth 1 -delete
"$javac_bin" --release 8 -encoding UTF-8 -nowarn -Xlint:none -cp "$server_lib/*" -d "$out" "${sources[@]}"
cp -R "$module_dir/src/main/resources/." "$out/"
mkdir -p "$out/com/on/ebx/refdata"
if [[ -f "$module_dir/../tools/version.sh" ]]; then
	bash "$module_dir/../tools/version.sh" > "$out/com/on/ebx/refdata/version.properties"
else
	printf 'version=%s\ncommit=unknown\nbuildTime=%s\n' "${REFDATA_VERSION:-unknown}" "$(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$out/com/on/ebx/refdata/version.properties"
fi
printf '%s classes -> %s (%s)\n' "$(find "$out" -name '*.class' | wc -l | tr -d ' ')" "$out" "$(grep '^version=' "$out/com/on/ebx/refdata/version.properties")"
if [[ ! -f "$module_dir/src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd" ]]; then
	echo "REFDATA-BUILD-3: warning: no data model (src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd); run tools/export_config.py against a hub" >&2
fi
