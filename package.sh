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
JAVA_REQUIRED=25

# Version majeure d'un JDK, lue dans son fichier "release" (ex. JAVA_VERSION="25.0.1" -> 25).
jdk_major() { sed -n 's/^JAVA_VERSION="\([0-9]*\).*/\1/p' "$1/release" 2>/dev/null || true; }

# JAVA_HOME n'est gardé que s'il pointe déjà vers un JDK 25 ; sinon (ex. JDK 21 par défaut)
# on cherche le JDK 25 installé via java_home (macOS). Le JAVA_HOME global n'est pas modifié.
if [[ "$(jdk_major "${JAVA_HOME:-}")" != "$JAVA_REQUIRED" ]]; then
  JAVA_HOME="$(/usr/libexec/java_home -v "$JAVA_REQUIRED" 2>/dev/null || true)"
fi
if [[ -z "$JAVA_HOME" || "$(jdk_major "$JAVA_HOME")" != "$JAVA_REQUIRED" ]]; then
  echo "JDK $JAVA_REQUIRED introuvable : installe-le ou lance JAVA_HOME=/chemin/jdk-$JAVA_REQUIRED ./package.sh" >&2
  exit 1
fi
# Exporté pour que mvnw compile aussi avec ce JDK, pas seulement jpackage.
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
echo "JDK utilisé : $JAVA_HOME"
JPACKAGE="$JAVA_HOME/bin/jpackage"
[ -x "$JPACKAGE" ] || { echo "jpackage introuvable dans $JAVA_HOME." >&2; exit 1; }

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
  # --jlink-options remplace les défauts de jpackage (dont --strip-native-commands) : le runtime
  # garde bin/java, que le lanceur natif exécute.
  "$JPACKAGE" --type app-image "${COMMON[@]}" --icon "$ROOT/packaging/icons/agenda.icns" \
      --mac-package-identifier com.agenda.copilot \
      --jlink-options "--strip-debug --no-man-pages --no-header-files"

  # Lanceur natif (Cocoa + WKWebView) : remplace l'exécutable principal généré par jpackage
  # pour que l'app possède l'identité Dock (clic Dock, Cmd+Tab, fenêtre minimisée).
  echo "[3/3] Lanceur natif macOS (swiftc + signature ad hoc)"
  command -v swiftc >/dev/null 2>&1 || {
    echo "swiftc introuvable : installe les outils de ligne de commande Xcode (xcode-select --install)." >&2
    exit 1
  }
  APP="$DIST/$NAME.app"
  # Nom de l'exécutable déclaré dans Info.plist (CFBundleExecutable).
  EXEC_NAME="$(plutil -extract CFBundleExecutable raw -o - "$APP/Contents/Info.plist")"
  swiftc -O -framework Cocoa -framework WebKit \
      "$ROOT/packaging/macos/AgendaLauncher.swift" -o "$APP/Contents/MacOS/$EXEC_NAME"
  # Le remplacement invalide la signature de jpackage : re-signature ad hoc avant le .dmg.
  codesign --force --deep -s - "$APP"
  "$JPACKAGE" --type dmg --name "$NAME" --app-version "$VERSION" --app-image "$DIST/$NAME.app" --dest "$DIST"
  echo "OK : $DIST/$NAME.app (glisse-la dans Applications ou le Dock)"
else
  "$JPACKAGE" --type app-image "${COMMON[@]}" --icon "$ROOT/packaging/icons/agenda.png"
  echo "OK : $DIST/$NAME/bin/$NAME"
fi
