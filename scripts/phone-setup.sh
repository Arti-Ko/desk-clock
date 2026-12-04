#!/usr/bin/env bash
# Ставит часы на телефон как выделенные настольные часы и связывает их с DeskClock на этом Маке.
# Телефон — по USB с включённой отладкой; DeskClock на Маке уже запускался (есть ключ пары).
# Просто подключить телефон к компьютеру можно и без скрипта: в часах долгое нажатие на время →
# «Подключить компьютер».
#
# Использование: scripts/phone-setup.sh [--build] [--owner | --release] [--serial SERIAL]
#   --build    пересобрать APK перед установкой
#   --owner    сделать часы владельцем устройства (полный режим киоска; на телефоне не должно быть аккаунтов)
#   --release  вернуть обычный телефон: снять киоск и домашний экран, часы остаются приложением
#   --serial  какой телефон, если подключено несколько
# Погода по умолчанию — Каспийск; другой город: LAT=55.75 LON=37.62 scripts/phone-setup.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PKG="org.sleepycoffee.deskclock"
APK="$ROOT/android/app/build/outputs/apk/debug/app-debug.apk"
CONFIG="$HOME/Library/Application Support/DeskClock/config.json"
BUILD=0
OWNER=0
RELEASE=0
SERIAL=""

while [ $# -gt 0 ]; do
    case "$1" in
        --build) BUILD=1 ;;
        --owner) OWNER=1 ;;
        --release) RELEASE=1 ;;
        --serial) SERIAL="$2"; shift ;;
        *) echo "непонятный ключ: $1"; exit 2 ;;
    esac
    shift
done

command -v adb >/dev/null || { echo "нет adb: brew install android-platform-tools"; exit 1; }
ADB=(adb)
if [ -n "$SERIAL" ]; then
    ADB=(adb -s "$SERIAL")
else
    COUNT="$(adb devices | awk 'NR>1 && $2=="device"' | wc -l | tr -d ' ')"
    [ "$COUNT" = "1" ] || { echo "подключено телефонов: $COUNT — укажи --serial (adb devices)"; exit 1; }
fi
step() { echo "==> $*"; }
phone() { "${ADB[@]}" shell "$@"; }

step "телефон: $(phone getprop ro.product.model | tr -d '\r'), Android $(phone getprop ro.build.version.release | tr -d '\r')"

if [ "$RELEASE" = 1 ]; then
    step "снимаю киоск и домашний экран"
    phone am start -n "$PKG/.MainActivity" --ez kiosk_off true >/dev/null
    sleep 1
    phone pm disable "$PKG/.Home" >/dev/null 2>&1 || true
    echo "готово: часы — обычное приложение, кнопка «Домой» ведёт в прежний лаунчер."
    exit 0
fi

if [ "$BUILD" = 1 ] || [ ! -f "$APK" ]; then
    step "собираю APK"
    (cd "$ROOT/android" && ./gradlew --console=plain -q assembleDebug)
fi

if [ ! -f "$CONFIG" ]; then
    step "запускаю DeskClock, чтобы появился ключ пары"
    open -a DeskClock
    for _ in $(seq 1 20); do [ -f "$CONFIG" ] && break; sleep 0.5; done
fi
[ -f "$CONFIG" ] || { echo "нет $CONFIG — поставь DeskClock: mac/Scripts/build.sh --install"; exit 1; }
TOKEN="$(plutil -extract token raw "$CONFIG")"
PORT="$(plutil -extract port raw "$CONFIG")"
MAC_IP="$(ipconfig getifaddr en0 2>/dev/null || ipconfig getifaddr en1 2>/dev/null || true)"
ZONE="$(readlink /etc/localtime | sed 's#.*/zoneinfo/##')"

step "ставлю приложение"
"${ADB[@]}" install -r "$APK" >/dev/null

step "часы — домашний экран"
phone pm enable "$PKG/.Home" >/dev/null
phone cmd package set-home-activity "$PKG/.Home" >/dev/null

step "микрофон, будильник и работа без экономии батареи"
phone pm grant "$PKG" android.permission.RECORD_AUDIO
phone dumpsys deviceidle whitelist +"$PKG" >/dev/null
phone settings put global stay_on_while_plugged_in 15

step "экран блокировки (снимется, только если на телефоне нет PIN)"
phone locksettings set-disabled true >/dev/null 2>&1 || echo "    PIN стоит — блокировка остаётся"

step "часовой пояс как на Маке: $ZONE"
phone service call alarm 3 s16 "$ZONE" >/dev/null

if [ "$OWNER" = 1 ]; then
    step "владелец устройства (полный режим часов)"
    phone dpm set-device-owner "$PKG/.kiosk.AdminReceiver" \
        || echo "    не вышло: удали аккаунты в «Настройки → Пароли и аккаунты» и запусти с --owner ещё раз"
fi

step "кабель: порт $PORT телефона → Мак (DeskClock дальше следит за этим сам)"
"${ADB[@]}" reverse "tcp:$PORT" "tcp:$PORT" >/dev/null

step "пара с Маком${MAC_IP:+ (Wi-Fi: $MAC_IP)}"
EXTRAS=(--es pair_token "$TOKEN")
[ -n "$MAC_IP" ] && EXTRAS+=(--es mac_host "$MAC_IP")
[ -n "${LAT:-}" ] && EXTRAS+=(--es lat "$LAT")
[ -n "${LON:-}" ] && EXTRAS+=(--es lon "$LON")
phone am start -n "$PKG/.MainActivity" "${EXTRAS[@]}" >/dev/null

WIFI="$(phone cmd wifi status 2>/dev/null | grep -c 'Wifi is connected' || true)"
echo
echo "готово. Часы на экране телефона."
[ "$WIFI" = "0" ] && echo "телефон не в Wi-Fi: без сети не будет погоды и точного времени, связь с Маком — только по кабелю."
exit 0
