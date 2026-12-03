#!/usr/bin/env bash
# ==============================================================================
# Build Standalone macOS Application Bundle: Agenda Copilot.app
# ==============================================================================

set -e

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BACKEND_DIR="$ROOT_DIR/backend"
FRONTEND_DIR="$ROOT_DIR/frontend"
SCRIPTS_DIR="$ROOT_DIR/scripts"
APP_NAME="Agenda Copilot"
APP_BUNDLE="$ROOT_DIR/${APP_NAME}.app"
TEMP_DIR="/tmp/agenda-copilot-build"

echo "==========================================================="
echo "🍏 Building Standalone macOS App: ${APP_NAME}.app"
echo "==========================================================="

mkdir -p "$TEMP_DIR"

# 1. Build Frontend into Backend Static Resources
echo ""
echo "📦 [1/4] Building Vue.js Frontend..."
cd "$FRONTEND_DIR"
npm run build

# 2. Package Spring Boot Backend (Embedded Fat JAR with Frontend inside)
echo ""
echo "📦 [2/4] Packaging Spring Boot Fat JAR..."
cd "$BACKEND_DIR"
if command -v mvn &> /dev/null; then
    mvn clean package -DskipTests
elif [ -f "./mvnw" ]; then
    ./mvnw clean package -DskipTests
else
    echo "❌ Error: Maven not found."
    exit 1
fi

JAR_FILE=$(find "$BACKEND_DIR/target" -name "*.jar" ! -name "*sources*" ! -name "*javadoc*" | head -n 1)
if [ -z "$JAR_FILE" ]; then
    echo "❌ Error: Built JAR file not found in $BACKEND_DIR/target"
    exit 1
fi
echo "✅ Built JAR: $JAR_FILE"

# 3. Generate App Icon (.icns)
echo ""
echo "🎨 [3/4] Generating macOS App Icon (AppIcon.icns)..."
swift "$SCRIPTS_DIR/generate_icon.swift" "$TEMP_DIR/icon_1024.png"

ICONSET_DIR="$TEMP_DIR/AppIcon.iconset"
mkdir -p "$ICONSET_DIR"

sips -z 16 16     "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_16x16.png" > /dev/null
sips -z 32 32     "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_16x16@2x.png" > /dev/null
sips -z 32 32     "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_32x32.png" > /dev/null
sips -z 64 64     "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_32x32@2x.png" > /dev/null
sips -z 128 128   "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_128x128.png" > /dev/null
sips -z 256 256   "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_128x128@2x.png" > /dev/null
sips -z 256 256   "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_256x256.png" > /dev/null
sips -z 512 512   "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_256x256@2x.png" > /dev/null
sips -z 512 512   "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_512x512.png" > /dev/null
sips -z 1024 1024 "$TEMP_DIR/icon_1024.png" --out "$ICONSET_DIR/icon_512x512@2x.png" > /dev/null

iconutil -c icns "$ICONSET_DIR" -o "$TEMP_DIR/AppIcon.icns"
echo "✅ Generated AppIcon.icns"

# 4. Assemble the .app Bundle
echo ""
echo "🏗️ [4/4] Assembling ${APP_NAME}.app Bundle..."
mkdir -p "$APP_BUNDLE/Contents/MacOS"
mkdir -p "$APP_BUNDLE/Contents/Resources"

# Copy JAR & Icon
cp "$JAR_FILE" "$APP_BUNDLE/Contents/Resources/app.jar"
cp "$TEMP_DIR/AppIcon.icns" "$APP_BUNDLE/Contents/Resources/AppIcon.icns"

# Create Info.plist
cat << 'EOF' > "$APP_BUNDLE/Contents/Info.plist"
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key>
    <string>en</string>
    <key>CFBundleExecutable</key>
    <string>AgendaCopilot</string>
    <key>CFBundleIconFile</key>
    <string>AppIcon</string>
    <key>CFBundleIdentifier</key>
    <string>com.agenda.copilot</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>Agenda Copilot</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>1.0.0</string>
    <key>CFBundleVersion</key>
    <string>1</string>
    <key>LSMinimumSystemVersion</key>
    <string>12.0</string>
    <key>NSHighResolutionCapable</key>
    <true/>
    <key>NSHumanReadableCopyright</key>
    <string>Copyright © 2026 Alexandre Ouimet. All rights reserved.</string>
</dict>
</plist>
EOF

# Compile Native Cocoa / WebKit Launcher
echo "⚡ Compiling Native macOS Window Executable (Swift + WebKit)..."
swiftc -O -framework Cocoa -framework WebKit "$SCRIPTS_DIR/main.swift" -o "$APP_BUNDLE/Contents/MacOS/AgendaCopilot"
chmod +x "$APP_BUNDLE/Contents/MacOS/AgendaCopilot"

# Ad-hoc sign the whole bundle (the linker-only signature is invalid once Info.plist/Resources are added; macOS kills the app)
codesign --force --deep -s - "$APP_BUNDLE"

# Also copy to ~/Applications if directory exists (for easy Spotlight / Launchpad / Dock access)
USER_APPS="$HOME/Applications"
if [ -d "$USER_APPS" ]; then
    cp -R "$APP_BUNDLE" "$USER_APPS/"
    echo "📲 Installed to $USER_APPS/${APP_NAME}.app"
fi

echo ""
echo "==========================================================="
echo "🎉 SUCCESS: ${APP_NAME}.app created!"
echo "   Location: $APP_BUNDLE"
if [ -d "$USER_APPS" ]; then
    echo "   Installed: $USER_APPS/${APP_NAME}.app"
fi
echo ""
echo "💡 To add to your Dock:"
echo "   1. Open Finder at: $ROOT_DIR"
echo "   2. Drag '${APP_NAME}.app' directly into your macOS Dock!"
echo "==========================================================="
