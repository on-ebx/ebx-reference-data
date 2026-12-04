#!/usr/bin/env bash
# Prints the version of the module as "key=value" lines (version, commit, buildTime), from git.
# version = `git describe --tags --always --dirty` without the leading "v"; with no tag in the history it is
# 0.0.0-<short hash>[-dirty]. REFDATA_VERSION overrides it (a release built from an exported tree).
# Usage: tools/version.sh            -> three lines, safe to append to a .properties file
#        tools/version.sh version    -> the version alone
#        tools/version.sh release    -> the version alone, but ONLY from a clean commit: exit 1 (REFDATA-VERSION-1) when a tracked
#                                       file is modified, an untracked file is not ignored, or the version ends in -dirty.
#                                       A release must be rebuildable from the commit it names. tools/package.sh uses it.
set -euo pipefail

tools_dir="$(cd "$(dirname "$0")" && pwd)"
repo_dir="$(cd "$tools_dir/.." && pwd)"

version="${REFDATA_VERSION:-}"
commit="unknown"
if git -C "$repo_dir" rev-parse --git-dir >/dev/null 2>&1; then
	commit="$(git -C "$repo_dir" rev-parse --short=10 HEAD 2>/dev/null || echo unknown)"
	if [[ -z "$version" ]]; then
		described="$(git -C "$repo_dir" describe --tags --always --dirty 2>/dev/null || true)"
		described="${described#v}"
		if [[ "$described" =~ ^[0-9]+\.[0-9]+ ]]; then
			version="$described"
		elif [[ -n "$described" ]]; then
			version="0.0.0-$described"
		fi
	fi
fi
version="${version:-0.0.0-unknown}"
version="${version//[^A-Za-z0-9._+-]/_}"

case "${1:-}" in
release)
	if [[ "$commit" == "unknown" ]]; then
		echo "REFDATA-VERSION-2: not a git checkout: a release version names a commit, and there is none." >&2
		exit 1
	fi
	changes="$(git -C "$repo_dir" status --porcelain 2>/dev/null || true)"
	if [[ -n "$changes" || "$version" == *-dirty ]]; then
		echo "REFDATA-VERSION-1: the tree has changes; commit (or stash) them and tag the commit before packaging:" >&2
		printf '%s\n' "$changes" | head -20 >&2
		exit 1
	fi
	echo "$version"
	;;
version)
	echo "$version"
	;;
*)
	printf 'version=%s\ncommit=%s\nbuildTime=%s\n' "$version" "$commit" "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
	;;
esac
