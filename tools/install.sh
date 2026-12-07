#!/usr/bin/env bash
# Installs the Reference Data Hub module. Two ways:
#
#   tools/install.sh war <tomcat-webapps-dir> [war-file]
#       A standard EBX server: copies the release war (default: ebx-reference-data.war next to this script's folder, or the
#       newest dist/ebx-reference-data-*.war) to <webapps>/ebx-reference-data.war. Tomcat deploys it; at startup the module
#       creates the ReferenceData dataspace, the ReferenceDataHub dataset and the perspective when they are missing (it never
#       overwrites them). An existing war is kept as ebx-reference-data.war.bak-<date>.
#
#   EBX_WORKSPACE=<workspace> [EBX_SERVER_DIR=<server>] tools/install.sh workspace
#       A development workspace (EBX modules served from their folders by a local Tomcat): compiles this checkout against
#       the server's lib/, copies the module next to the other modules (sources, webapp, target/classes) and declares the
#       Tomcat context when it is missing. EBX_SERVER_DIR is the Tomcat base folder (with lib/ and conf/); by default, the
#       first *-server folder of the workspace that has one. Run it with the workspace's Tomcat STOPPED (a class replaced
#       under a running Tomcat gives NoSuchMethodError).
#
# Then check the installation: tools/smoke.sh <base-url> (read-only).
# Exit codes: 1 Tomcat running (workspace mode), 2 usage / missing file / build failed, 3 EBX_WORKSPACE or EBX_SERVER_DIR missing or wrong.
set -euo pipefail
tools_dir="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$tools_dir/.." && pwd)"
mode="${1:-}"

case "$mode" in
war)
	webapps="${2:-}"
	[[ -n "$webapps" && -d "$webapps" ]] || { echo "REFDATA-INSTALL-1: give the Tomcat webapps folder of the EBX server: tools/install.sh war <webapps-dir> [war-file]" >&2; exit 2; }
	[[ -f "$webapps/ebx.war" || -d "$webapps/ebx" || -d "$webapps/ebx-root-1.0" || -n "$(ls "$webapps" | grep -E '^ebx' || true)" ]] || \
		echo "WARN: no ebx web application found in $webapps: is it the webapps folder of the EBX server?" >&2
	war="${3:-}"
	if [[ -z "$war" ]]; then
		if [[ -f "$root/ebx-reference-data.war" ]]; then war="$root/ebx-reference-data.war"
		else war="$(ls -t "$root"/dist/ebx-reference-data-*.war 2>/dev/null | head -n 1 || true)"; fi
	fi
	[[ -n "$war" && -f "$war" ]] || { echo "REFDATA-INSTALL-2: no war found: build one with tools/package.sh or give its path." >&2; exit 2; }
	unzip -tq "$war" >/dev/null 2>&1 || { echo "REFDATA-INSTALL-3: $war is not a valid war." >&2; exit 2; }
	listing="$(unzip -l "$war")"   # captured first: under pipefail, grep -q closing the pipe early would fail the test
	[[ "$listing" == *"WEB-INF/classes/com/on/ebx/refdata/RefDataModuleRegistration.class"* ]] || { echo "REFDATA-INSTALL-3: $war is not the Reference Data Hub module." >&2; exit 2; }
	target="$webapps/ebx-reference-data.war"
	if [[ -f "$target" ]]; then
		cp "$target" "$target.bak-$(date +%Y%m%d-%H%M%S)"
		echo "previous war kept: $target.bak-*"
	fi
	# copy then rename, so Tomcat never sees a half-written war
	cp "$war" "$webapps/.ebx-reference-data.war.part"
	mv -f "$webapps/.ebx-reference-data.war.part" "$target"
	version="$(unzip -p "$war" WEB-INF/classes/com/on/ebx/refdata/version.properties 2>/dev/null | sed -n 's/^version=//p')"
	echo "installed $target (version ${version:-unknown}). Tomcat deploys it within a few seconds; then run tools/smoke.sh <base-url>."
	;;
workspace)
	[[ -n "${EBX_WORKSPACE:-}" ]] || { echo "REFDATA-INSTALL-4: EBX_WORKSPACE is not set: export it to the development workspace folder (the one that holds the EBX modules and the server folder)." >&2; exit 3; }
	ws="${EBX_WORKSPACE%/}"
	server="${EBX_SERVER_DIR:-}"
	if [[ -z "$server" ]]; then
		for c in "$ws"/*-server; do
			if [[ -d "$c/lib" && -d "$c/conf" ]]; then server="$c"; break; fi
		done
	fi
	server="${server%/}"
	[[ -n "$server" && -d "$server/lib" && -d "$server/conf" ]] || { echo "REFDATA-INSTALL-5: no server folder with lib/ and conf/ found in '$ws': set EBX_SERVER_DIR to the Tomcat base folder." >&2; exit 3; }
	[[ -f "$server/lib/ebx.jar" || -f "$server/lib/ebx-lib.jar" ]] || { echo "REFDATA-INSTALL-5: '$server/lib' holds no ebx.jar or ebx-lib.jar: is EBX_SERVER_DIR the EBX server?" >&2; exit 3; }
	for pid in $(pgrep -f "org.apache.catalina.startup.Bootstrap" 2>/dev/null || true); do
		cmd="$(ps -o command= -p "$pid" 2>/dev/null || true)"
		if [[ "$cmd" == *"-Dcatalina.base=$ws/"* || "$cmd" == *"-Dcatalina.base=$server"* ]]; then
			echo "REFDATA-INSTALL-6: the Tomcat of $ws is running (pid $pid): stop it first." >&2; exit 1
		fi
	done
	src="$root/ebx-reference-data"
	[[ -d "$src/src/main/java" ]] || { echo "REFDATA-INSTALL-7: no module sources under $src (workspace mode needs a checkout, not a release zip)." >&2; exit 2; }
	work="$(mktemp -d "${TMPDIR:-/tmp}/refdata-install.XXXXXX")"
	trap 'rm -rf "$work"' EXIT
	EBX_LIB_DIR="$server/lib" bash "$src/build.sh" "$work/classes" || { echo "REFDATA-INSTALL-8: the build failed: nothing was installed." >&2; exit 2; }
	dst="$ws/ebx-reference-data"
	mkdir -p "$dst"
	rsync -a --delete --exclude '/ebx-reference-data/target' --exclude '.git' --exclude '/dist' --exclude '.DS_Store' --exclude '/_to_delete' \
		--exclude '/.project' --exclude '/.classpath' --exclude '/.settings' "$root/" "$dst/"
	mkdir -p "$dst/ebx-reference-data/target/classes"
	rsync -a --delete "$work/classes/" "$dst/ebx-reference-data/target/classes/"
	context="$server/conf/Catalina/localhost/ebx-reference-data.xml"
	# the template points next to the server folder; a server kept elsewhere gets the module's absolute path
	ctx_src="$work/context.xml"
	if [[ "$(cd "$server/.." && pwd)" == "$(cd "$ws" && pwd)" ]]; then cp "$root/tools/deployment/ebx-reference-data.xml" "$ctx_src"
	else sed "s|\${catalina.base}/../ebx-reference-data|$dst|g" "$root/tools/deployment/ebx-reference-data.xml" > "$ctx_src"; fi
	if [[ ! -f "$context" ]]; then
		mkdir -p "$(dirname "$context")"
		cp "$ctx_src" "$context"
		echo "context declared: $context"
	elif ! grep -q "ebx-reference-data/ebx-reference-data/src/main/webapp" "$context"; then
		cp "$context" "$context.bak-$(date +%Y%m%d)"
		cp "$ctx_src" "$context"
		echo "context updated to the module subfolder (previous one kept as .bak): $context"
	fi
	echo "installed in $dst ($(sed -n 's/^version=//p' "$work/classes/com/on/ebx/refdata/version.properties")); start Tomcat, then run tools/smoke.sh <base-url>."
	;;
*)
	sed -n 2,17p "$0"
	exit 2
	;;
esac
