#!/usr/bin/env bash
# ==============================================================================
# Agenda Copilot : application macOS (ou Linux) autonome (jpackage, runtime Java embarqué).
#   ./package.sh        -> dist/Agenda Copilot.app (+ .dmg sur macOS)
# jpackage ne fait pas de compilation croisée : lancer ce script sur la plateforme cible.
# Prérequis : JDK 25 (JAVA_HOME ou java_home), Node 18+.
# ==============================================================================
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NAME="Agenda Copilot"
VERSION="1.0.0"
JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 25 2>/dev/null || true)}"
JPACKAGE="$JAVA_HOME/bin/jpackage"
[ -x "$JPACKAGE" ] || { echo "jpackage introuvable : installe un JDK 25." >&2; exit 1; }

echo "[1/3] Interface (Vite)"
(cd "$ROOT/frontend" && npm ci --no-audit --no-fund && npm run build)

echo "[2/3] Backend (tests + jar)"
(cd "$ROOT/backend" && ./mvnw -B -q package)

echo "[3/3] jpackage"
DIST="$ROOT/dist"
INPUT="$ROOT/backend/target/jpackage-input"
rm -rf "$DIST" "$INPUT" && mkdir -p "$INPUT"
cp "$ROOT/backend/target/agenda-copilot.jar" "$INPUT/"

COMMON=(--name "$NAME" --app-version "$VERSION" --vendor "Agenda Copilot"
        --input "$INPUT" --main-jar agenda-copilot.jar
        --java-options -Dspring.profiles.active=desktop --java-options -Xmx512m
        --dest "$DIST")

if [[ "$(uname)" == "Darwin" ]]; then
  "$JPACKAGE" --type app-image "${COMMON[@]}" --icon "$ROOT/packaging/icons/agenda.icns" \
      --mac-package-identifier com.agenda.copilot
  "$JPACKAGE" --type dmg --name "$NAME" --app-version "$VERSION" --app-image "$DIST/$NAME.app" --dest "$DIST"
  echo "OK : $DIST/$NAME.app (glisse-la dans Applications ou le Dock)"
else
  "$JPACKAGE" --type app-image "${COMMON[@]}" --icon "$ROOT/packaging/icons/agenda.png"
  echo "OK : $DIST/$NAME/bin/$NAME"
fi
