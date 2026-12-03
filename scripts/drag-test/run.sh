#!/usr/bin/env bash
# Builds the drag test harness + driver and runs real mouse-drag tests.
# Usage: scripts/drag-test/run.sh [baseline]
#   baseline  -> use plain WKWebView + isMovableByWindowBackground (expected to FAIL on header cases)
set -e
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="/tmp/agenda-drag-test"
mkdir -p "$OUT"

swiftc -O -framework Cocoa -framework WebKit "$DIR/main.swift" "$DIR/../WindowDrag.swift" -o "$OUT/dragtest"
swiftc -O -framework Cocoa "$DIR/drive.swift" -o "$OUT/drive"

if [ "$1" = "baseline" ]; then export AGENDA_DRAG_TEST_BASELINE=1; fi
"$OUT/dragtest" &
APP_PID=$!
trap 'kill $APP_PID 2>/dev/null' EXIT
sleep 2
set +e
"$OUT/drive"
RC=$?
exit $RC
