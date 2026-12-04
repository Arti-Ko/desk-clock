#!/usr/bin/env bash
# Собирает DeskClock.app: релизный бинарник, Info.plist с описаниями доступа и ad-hoc подпись.
# Использование: Scripts/build.sh [--install]
#   --install  кладёт в /Applications и перезапускает DeskClock.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_NAME="DeskClock"
BUNDLE_ID="org.sleepycoffee.deskclock"
VERSION="$(tr -d '[:space:]' < "$ROOT/VERSION")"
BUILD_NUMBER="$(git -C "$ROOT" rev-list --count HEAD 2>/dev/null || echo 1)"
DIST="$ROOT/dist"
APP="$DIST/$APP_NAME.app"

# Глобальный git этой машины (safe.bareRepository=explicit) ломает SwiftPM.
export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=safe.bareRepository GIT_CONFIG_VALUE_0=all

cd "$ROOT"

echo "==> DeskClock $VERSION ($BUILD_NUMBER)"
swift build -c release
BINARY="$(swift build -c release --show-bin-path)/$APP_NAME"
[ -x "$BINARY" ] || { echo "не найден бинарник $BINARY"; exit 1; }

echo "==> собираю бандл"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp "$BINARY" "$APP/Contents/MacOS/$APP_NAME"

cat > "$APP/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleName</key><string>$APP_NAME</string>
    <key>CFBundleDisplayName</key><string>$APP_NAME</string>
    <key>CFBundleExecutable</key><string>$APP_NAME</string>
    <key>CFBundleIdentifier</key><string>$BUNDLE_ID</string>
    <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
    <key>CFBundleDevelopmentRegion</key><string>ru</string>
    <key>CFBundlePackageType</key><string>APPL</string>
    <key>CFBundleShortVersionString</key><string>$VERSION</string>
    <key>CFBundleVersion</key><string>$BUILD_NUMBER</string>
    <key>LSMinimumSystemVersion</key><string>26.0</string>
    <key>LSUIElement</key><true/>
    <key>LSApplicationCategoryType</key><string>public.app-category.utilities</string>
    <key>NSPrincipalClass</key><string>NSApplication</string>
    <key>NSHighResolutionCapable</key><true/>
    <key>NSCalendarsFullAccessUsageDescription</key>
    <string>Часы показывают ближайшую встречу из календаря.</string>
    <key>NSRemindersFullAccessUsageDescription</key>
    <string>Часы показывают, сколько напоминаний на сегодня.</string>
    <key>NSSpeechRecognitionUsageDescription</key>
    <string>Голосовые заметки с часов превращаются в текст.</string>
    <key>NSLocalNetworkUsageDescription</key>
    <string>Часы на телефоне подключаются к Маку по Wi-Fi.</string>
    <key>NSBonjourServices</key>
    <array><string>_deskclock._tcp</string></array>
    <key>CFBundleDocumentTypes</key>
    <array>
        <dict>
            <key>CFBundleTypeName</key><string>Гифка для часов</string>
            <key>CFBundleTypeRole</key><string>Viewer</string>
            <key>LSHandlerRank</key><string>Alternate</string>
            <key>LSItemContentTypes</key>
            <array>
                <string>com.compuserve.gif</string>
                <string>org.webmproject.webp</string>
                <string>public.png</string>
                <string>public.jpeg</string>
            </array>
        </dict>
    </array>
    <key>NSHumanReadableCopyright</key><string>DeskClock</string>
</dict>
</plist>
PLIST

echo "==> подписываю"
codesign --force --deep --sign - --timestamp=none "$APP" >/dev/null

if [ "${1:-}" != "--install" ]; then
    echo "готово: $APP"
    exit 0
fi

echo "==> ставлю в /Applications"
pkill -x "$APP_NAME" 2>/dev/null && sleep 0.5 || true
rm -rf "/Applications/$APP_NAME.app"
cp -R "$APP" "/Applications/$APP_NAME.app"
open "/Applications/$APP_NAME.app"
echo "готово: /Applications/$APP_NAME.app"
