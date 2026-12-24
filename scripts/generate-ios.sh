#!/usr/bin/env bash
# Creates ios/BoxPilot.xcodeproj from ios/project.yml. Needs XcodeGen.
# DEVELOPMENT_TEAM signs with your team; BUILD_NUMBER is set by CI.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
export BOXPILOT_VERSION="$(tr -d '[:space:]' < "$root/shared/version.txt")"
export SING_BOX_VERSION="$(sed -nE 's/^SING_BOX_VERSION=.*:-v([0-9.]+).*/\1/p' "$root/scripts/build-libbox.sh")"
export BUILD_NUMBER="${BUILD_NUMBER:-1}"
export DEVELOPMENT_TEAM="${DEVELOPMENT_TEAM:-}"
python3 "$root/scripts/gen-strings.py"
cd "$root/ios"
xcodegen generate --spec project.yml
