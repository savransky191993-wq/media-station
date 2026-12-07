#!/bin/bash
# Выпуск обновления в папку репозитория.
#   ./publish.sh ui  "что нового"   — только интерфейс (прилетит само, без установки)
#   ./publish.sh apk "что нового"   — новая версия приложения (versionCode +1) и интерфейс
set -euo pipefail
cd "$(dirname "$0")"
KIND=${1:-ui}; NOTES=${2:-}
mkdir -p release/ui release/app
UI=$(python3 -c "import json;print(json.load(open('release/version.json')).get('ui',0))" 2>/dev/null || echo 0)
APK=$(grep -o 'versionCode="[0-9]*"' AndroidManifest.xml | grep -o '[0-9]*')
cp assets/ui/index.html release/ui/index.html
UI=$((UI+1))
if [ "$KIND" = apk ]; then
  APK=$((APK+1)); NAME="1.$((APK-1))"
  sed -i "s/versionCode=\"[0-9]*\"/versionCode=\"$APK\"/; s/versionName=\"[^\"]*\"/versionName=\"$NAME\"/" AndroidManifest.xml
  ./build.sh
  cp build/media-station.apk release/app/media-station.apk
fi
[ -f release/app/media-station.apk ] || { ./build.sh; cp build/media-station.apk release/app/media-station.apk; }
python3 - "$UI" "$APK" "$NOTES" <<'PY'
import json,sys,time
json.dump({"ui":int(sys.argv[1]),"apk":int(sys.argv[2]),"ui_file":"ui/index.html","apk_file":"app/media-station.apk.b64",
           "notes":sys.argv[3],"released":time.strftime("%Y-%m-%d %H:%M")},open("release/version.json","w"),ensure_ascii=False,indent=1)
PY
base64 -w 76 release/app/media-station.apk > release/app/media-station.apk.b64
cat release/version.json
