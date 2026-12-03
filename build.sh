#!/usr/bin/env bash
# Compiles the module into target/classes with the jars of ebx-ps-fasttrack-server/lib only (no Maven needed;
# pom.xml gives the same result with `mvn package` when the EBX jars are in your repository).
# Usage: ./build.sh            -> compiles into target/classes (the folder Tomcat serves in development)
#        ./build.sh /tmp/out   -> compiles elsewhere (safe while Tomcat runs)
# EBX_LIB_DIR overrides where the EBX jars are (default: ../ebx-ps-fasttrack-server/lib).
set -euo pipefail

module_dir="$(cd "$(dirname "$0")" && pwd)"
server_lib="${EBX_LIB_DIR:-$module_dir/../ebx-ps-fasttrack-server/lib}"
out="${1:-$module_dir/target/classes}"
version="$(cat "$module_dir/VERSION" 2>/dev/null || echo dev)"

# ebx-lib.jar is FastTrack's name for the EBX jar, ebx.jar the standard distribution's (same jar)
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
commit="$(git -C "$module_dir" rev-parse --short HEAD 2>/dev/null || echo unknown)"
printf 'version=%s\ncommit=%s\nbuild=%s\n' "$version" "$commit" "$(date -u +%Y%m%d%H%M%S)" > "$out/com/on/ebx/refdata/version.properties"
printf '%s classes -> %s (version %s)\n' "$(find "$out" -name '*.class' | wc -l | tr -d ' ')" "$out" "$version"
if [[ ! -f "$module_dir/src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd" ]]; then
	echo "REFDATA-BUILD-3: warning: no data model yet (src/main/webapp/WEB-INF/ebx/schemas/ReferenceDataHub.xsd); run tools/export_config.py against a hub" >&2
fi
