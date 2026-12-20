#!/usr/bin/env bash
# Prints the CHANGELOG.md section for a release tag (v0.21 -> "## [0.21]").
set -euo pipefail
tag=${1:?Release tag required}
version=${tag#v}
changelog=${2:-CHANGELOG.md}
notes=$(awk -v heading="## [$version]" '
  index($0, heading) == 1 { found = 1; next }
  found && /^## \[/ { exit }
  found && /^\[[^]]+\]: / { exit }
  found { print }
' "$changelog")
if [[ -z "${notes//[[:space:]]/}" ]]; then
  echo "CHANGELOG.md has no section for $version." >&2
  exit 1
fi
printf '%s\n' "$notes"
