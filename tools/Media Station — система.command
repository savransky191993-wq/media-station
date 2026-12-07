#!/bin/bash
# Savransky Media Station — включение режима «система» (один раз).
# Mac подключается к приставке по Wi-Fi (отладка по Wi-Fi Android) и:
#   • делает Media Station владельцем устройства — обновления без подтверждения, разрешения сами,
#     Media Station всегда главный экран;
#   • включает «громкость мышью» поверх любых приложений;
#   • включает местоположение (нужно Android для списка Wi-Fi сетей).
# Ничего не удаляет. Выключить режим можно в Media Station: Настройки → Об устройстве.

PKG="media.savransky.station"
APK_URL="https://raw.githubusercontent.com/savransky191993-wq/media-station/main/app/media-station.apk"
TOOLS="$HOME/Library/MediaStation"
G=$'\033[1;32m'; Y=$'\033[1;33m'; R=$'\033[1;31m'; B=$'\033[1m'; N=$'\033[0m'

say()  { printf '%s\n' "$*"; }
ok()   { printf '%s✓ %s%s\n' "$G" "$*" "$N"; }
warn() { printf '%s! %s%s\n' "$Y" "$*" "$N"; }
die()  { printf '%s✗ %s%s\n' "$R" "$*" "$N"; say ""; read -r -p "Нажми Enter, чтобы закрыть окно…" _; exit 1; }

clear
say "${B}Savransky Media Station — режим «система»${N}"
say "────────────────────────────────────────────"
say ""

# 1. adb
ADB="$(command -v adb || true)"
if [ -z "$ADB" ] && [ -x "$TOOLS/platform-tools/adb" ]; then ADB="$TOOLS/platform-tools/adb"; fi
if [ -z "$ADB" ]; then
  say "Скачиваю инструменты Android от Google (один раз, ~10 МБ)…"
  mkdir -p "$TOOLS"
  curl -fsSL "https://dl.google.com/android/repository/platform-tools-latest-darwin.zip" -o "$TOOLS/pt.zip" || die "Не удалось скачать. Проверь интернет."
  (cd "$TOOLS" && unzip -qo pt.zip && rm -f pt.zip) || die "Не удалось распаковать."
  xattr -dr com.apple.quarantine "$TOOLS/platform-tools" 2>/dev/null
  ADB="$TOOLS/platform-tools/adb"
fi
ok "Инструменты готовы"
say ""

# 2. сопряжение
say "${B}Шаг 1. На приставке${N}"
say "  Media Station → Настройки → Об устройстве → «Для разработчиков» →"
say "  включи ${B}«Отладка по Wi-Fi»${N} → открой её → ${B}«Подключить устройство с помощью кода»${N}."
say "  На экране появятся ${B}IP-адрес и порт${N} (например 192.168.1.57:37123) и ${B}6-значный код${N}."
say "  Mac и приставка должны быть в одной домашней сети."
say ""
while :; do
  IFS= read -r -p "IP-адрес и порт из окна с кодом: " PAIR
  PAIR="${PAIR// /}"
  IFS= read -r -p "6-значный код: " CODE
  CODE="${CODE// /}"
  OUT="$("$ADB" pair "$PAIR" "$CODE" 2>&1)"
  if printf '%s' "$OUT" | grep -qi "success"; then ok "Mac сопряжён с приставкой"; break; fi
  warn "Не получилось: $OUT"
  warn "Проверь адрес и код (код меняется каждый раз) и попробуй снова."
done
say ""
say "${B}Шаг 2.${N} Закрой окно с кодом. На экране «Отладка по Wi-Fi» вверху написан"
say "  ${B}«IP-адрес и порт»${N} — порт там ${B}другой${N}, чем был в окне с кодом."
while :; do
  IFS= read -r -p "IP-адрес и порт с главного экрана «Отладка по Wi-Fi»: " ADDR
  ADDR="${ADDR// /}"
  OUT="$("$ADB" connect "$ADDR" 2>&1)"
  if printf '%s' "$OUT" | grep -qi "connected"; then ok "Подключено к приставке"; break; fi
  warn "Не получилось: $OUT"
done
A() { "$ADB" -s "$ADDR" "$@"; }
SH() { "$ADB" -s "$ADDR" shell "$@" 2>&1 | tr -d '\r'; }
say ""
say "Приставка: $(SH getprop ro.product.model) · Android $(SH getprop ro.build.version.release)"
say ""

# 3. свежая версия Media Station (нужна 1.6+)
VC="$(SH dumpsys package $PKG | grep -m1 versionCode | sed -E 's/.*versionCode=([0-9]+).*/\1/')"
if [ -z "$VC" ] || [ "$VC" -lt 7 ] 2>/dev/null; then
  say "Ставлю свежую Media Station…"
  curl -fsSL "$APK_URL" -o "$TOOLS/media-station.apk" || die "Не удалось скачать приложение."
  A install -r "$TOOLS/media-station.apk" >/dev/null 2>&1 || die "Не удалось установить приложение."
  ok "Media Station обновлена"
else
  ok "Media Station уже свежая"
fi

# 4. владелец устройства
OUT="$(SH dpm set-device-owner $PKG/.Admin)"
if printf '%s' "$OUT" | grep -qi "success\|already"; then
  ok "Режим «система» включён"
elif SH dumpsys device_policy | grep -q "$PKG"; then
  ok "Режим «система» уже был включён"
else
  warn "Android не дал включить режим «система»:"
  say "  $OUT"
  if printf '%s' "$OUT" | grep -qi "account"; then
    warn "На приставке есть аккаунт (Google или другой). Удали его: Настройки Android → Аккаунты,"
    warn "потом запусти этот скрипт ещё раз. Остальное ниже всё равно настрою."
  fi
fi

# 5. права и службы
SH pm grant $PKG android.permission.WRITE_SECURE_SETTINGS >/dev/null && ok "Разрешение на системные настройки выдано"
SH appops set $PKG WRITE_SETTINGS allow >/dev/null
SH pm grant $PKG android.permission.ACCESS_FINE_LOCATION >/dev/null
SH pm grant $PKG android.permission.ACCESS_COARSE_LOCATION >/dev/null
SH cmd location set-location-enabled true >/dev/null
SVC="$PKG/$PKG.VolumeService"
CUR="$(SH settings get secure enabled_accessibility_services)"
case "$CUR" in
  *"$SVC"*) ;;
  ""|null) SH settings put secure enabled_accessibility_services "$SVC" >/dev/null ;;
  *) SH settings put secure enabled_accessibility_services "$CUR:$SVC" >/dev/null ;;
esac
SH settings put secure accessibility_enabled 1 >/dev/null
ok "Громкость мышью поверх приложений включена (кнопка «Вперёд»)"
SH cmd package set-home-activity $PKG/.MainActivity >/dev/null
SH am start -n $PKG/.MainActivity >/dev/null
ok "Media Station — главный экран"
say ""
say "${G}${B}Готово!${N} «Отладку по Wi-Fi» на приставке теперь можно выключить."
say "Выключить режим «система»: Media Station → Настройки → Об устройстве."
say ""
read -r -p "Нажми Enter, чтобы закрыть окно…" _
