#!/bin/bash
# Savransky Media Station — громкость боковым колесом мыши в любом приложении.
# Ставит на приставку маленькую системную службу (нужна отладочная прошивка userdebug — у Orange Pi она такая).
# Служба только читает колесо мыши и передаёт его Media Station. Удалить: запусти этот файл и выбери «удалить».

PKG="media.savransky.station"
APK_URL="https://raw.githubusercontent.com/savransky191993-wq/media-station/main/app/media-station-24.apk"
TOOLS="$HOME/Library/MediaStation"
ADB="$TOOLS/platform-tools/adb"
G=$'\033[1;32m'; Y=$'\033[1;33m'; R=$'\033[1;31m'; B=$'\033[1m'; N=$'\033[0m'
ok()   { printf '%s✓ %s%s\n' "$G" "$*" "$N"; }
warn() { printf '%s! %s%s\n' "$Y" "$*" "$N"; }
die()  { printf '%s✗ %s%s\n' "$R" "$*" "$N"; echo; read -r -p "Нажми Enter, чтобы закрыть окно…" _; exit 1; }

clear
echo "${B}Savransky Media Station — громкость колесом в любом приложении${N}"
echo "────────────────────────────────────────────────────────────"
[ -x "$ADB" ] || die "Сначала запусти «Media Station — система.command» — он скачивает инструменты."

connect() {
  while :; do
    echo
    echo "На приставке: Настройки Android → Для разработчиков → ${B}Отладка по Wi-Fi${N} (включена)."
    IFS= read -r -p "IP-адрес и порт с этого экрана (например 192.168.1.179:41131): " D
    D="${D// /}"
    OUT="$("$ADB" connect "$D" 2>&1)"
    if printf '%s' "$OUT" | grep -qi "connected"; then ok "Подключено к приставке"; return; fi
    warn "Не получилось: $OUT"
  done
}
S()  { "$ADB" -s "$D" shell "$@" 2>&1 | tr -d '\r'; }
SU() { "$ADB" -s "$D" shell "su 0 sh -c '$1'" 2>&1 | tr -d '\r'; }

connect
[ "$(S getprop ro.debuggable)" = "1" ] || die "Прошивка не отладочная — так сделать не получится."
[ "$(SU id | grep -c 'uid=0')" = "1" ] || die "Нет системного доступа (su)."

echo
read -r -p "Установить (Enter) или удалить службу (напиши «удалить»)? " MODE

writable() { SU 'touch /system/etc/init/.ms && rm /system/etc/init/.ms && echo RW' | grep -q RW; }

if ! writable; then
  echo "Открываю системный раздел для записи (штатный способ Android для отладочных прошивок)…"
  OUT="$(SU remount)"; echo "$OUT" | tail -5
  if ! writable; then
    if printf '%s' "$OUT" | grep -qi "reboot"; then
      warn "Android просит перезагрузку — перезагружаю приставку."
      S reboot >/dev/null; "$ADB" disconnect "$D" >/dev/null 2>&1
      echo "Подожди, пока приставка загрузится (около минуты), снова включи ${B}Отладку по Wi-Fi${N}"
      echo "и введи новый адрес — код вводить не нужно."
      connect
      OUT="$(SU remount)"; echo "$OUT" | tail -5
    fi
  fi
  writable || die "Не удалось открыть системный раздел. Пришли этот экран в чат — разберёмся."
fi
ok "Системный раздел доступен"

if [ "$MODE" = "удалить" ]; then
  SU 'pkill -f WheelDaemon; pkill -f mswheel.sh; rm -f /system/etc/init/mswheel.rc /system/bin/mswheel.sh' >/dev/null
  ok "Служба колеса удалена"; echo; read -r -p "Нажми Enter, чтобы закрыть окно…" _; exit 0
fi

echo "Ставлю свежую Media Station (2.2.8)…"
curl -fsSL "$APK_URL" -o "$TOOLS/ms.apk" || die "Не удалось скачать приложение."
"$ADB" -s "$D" install -r "$TOOLS/ms.apk" >/dev/null 2>&1 && ok "Media Station 2.2.8 установлена" || warn "Приложение не обновилось — продолжаю"

cat > "$TOOLS/mswheel.sh" <<'SH'
#!/system/bin/sh
# Media Station: служба колеса громкости (перезапускается сама)
while true; do
  P=$(pm path media.savransky.station 2>/dev/null | head -n1 | cut -d: -f2)
  if [ -n "$P" ]; then CLASSPATH="$P" app_process /system/bin media.savransky.station.WheelDaemon; fi
  sleep 5
done
SH
cat > "$TOOLS/mswheel.rc" <<'RC'
service mswheel /system/bin/sh /system/bin/mswheel.sh
    user root
    group root input inet
    seclabel u:r:su:s0
    disabled
    oneshot

on property:sys.boot_completed=1
    start mswheel
RC
"$ADB" -s "$D" push "$TOOLS/mswheel.sh" /data/local/tmp/mswheel.sh >/dev/null || die "Не удалось передать файл."
"$ADB" -s "$D" push "$TOOLS/mswheel.rc" /data/local/tmp/mswheel.rc >/dev/null || die "Не удалось передать файл."
SU 'cp /data/local/tmp/mswheel.sh /system/bin/mswheel.sh && chmod 755 /system/bin/mswheel.sh && cp /data/local/tmp/mswheel.rc /system/etc/init/mswheel.rc && chmod 644 /system/etc/init/mswheel.rc && echo DONE' | grep -q DONE || die "Не удалось записать службу."
ok "Служба записана — будет запускаться сама при каждом включении"

SU 'pkill -f WheelDaemon; pkill -f mswheel.sh' >/dev/null
"$ADB" -s "$D" shell "su 0 setsid sh /system/bin/mswheel.sh </dev/null >/dev/null 2>&1 &" >/dev/null 2>&1 &
sleep 4
if SU 'ps -A -o ARGS' | grep -q WheelDaemon; then ok "Служба колеса запущена"; else warn "Служба не запустилась сразу — заработает после перезагрузки"; fi
S am start -n $PKG/.MainActivity >/dev/null
echo
echo "${G}${B}Готово!${N} Открой любое приложение и покрути ${B}боковое колесо${N} — появится шкала громкости."
echo "Если направление неудобное — скажи в чате, разверну."
echo
read -r -p "Нажми Enter, чтобы закрыть окно…" _
