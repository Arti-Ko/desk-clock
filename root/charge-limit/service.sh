#!/system/bin/sh
# Лимит заряда для телефона-часов: выше STOP зарядка выключается, ниже START — включается.
# Пороги можно поменять в limits рядом («50 60»), применяются в течение минуты.
# Работает как служба Magisk (late_start), лог — последние строки в charge.log рядом.

MODDIR=${0%/*}
LOG="$MODDIR/charge.log"
BATTERY=/sys/class/power_supply/battery

# Узел и значения «заряжать» / «не заряжать». Первый найденный побеждает:
# battery_charging_enabled останавливает только заряд (телефон питается от кабеля),
# input_suspend отключает вход целиком — тогда телефон живёт от батареи до START.
pick_switch() {
    for entry in \
        "$BATTERY/battery_charging_enabled 1 0" \
        "$BATTERY/charging_enabled 1 0" \
        "$BATTERY/input_suspend 0 1"; do
        set -- $entry
        if [ -w "$1" ]; then
            echo "$entry"
            return 0
        fi
    done
    return 1
}

log() {
    echo "$(date '+%F %T') $*" >> "$LOG"
    tail -n 200 "$LOG" > "$LOG.tmp" && mv "$LOG.tmp" "$LOG"
}

until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 5; done

SWITCH=$(pick_switch) || { log "нет узла управления зарядом — лимит не работает"; exit 0; }
set -- $SWITCH
NODE=$1; ON=$2; OFF=$3
log "узел $NODE (заряжать=$ON, стоп=$OFF)"
STATE=""

while true; do
    read -r START STOP < "$MODDIR/limits" 2>/dev/null
    START=${START:-50}; STOP=${STOP:-60}
    LEVEL=$(cat "$BATTERY/capacity")
    if [ "$LEVEL" -ge "$STOP" ] && [ "$STATE" != "off" ]; then
        echo "$OFF" > "$NODE" && STATE=off && log "$LEVEL% — заряд остановлен"
    elif [ "$LEVEL" -le "$START" ] && [ "$STATE" != "on" ]; then
        echo "$ON" > "$NODE" && STATE=on && log "$LEVEL% — заряд включён"
    fi
    sleep 60
done
