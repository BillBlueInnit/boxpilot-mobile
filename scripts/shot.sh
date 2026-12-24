#!/usr/bin/env bash
# Saves a screenshot of the connected device: scripts/shot.sh name [scale]
set -euo pipefail
out="$(cd "$(dirname "$0")/.." && pwd)/build/shots"
mkdir -p "$out"
adb exec-out screencap -p > "$out/$1.png"
