#!/bin/bash
# Сборка APK без Gradle: aapt + javac + dx + zipalign + apksigner
set -euo pipefail
cd "$(dirname "$0")"
SDK=/usr/lib/android-sdk/platforms/android-23/android.jar
VC=$(grep -o 'versionCode="[0-9]*"' AndroidManifest.xml | grep -o '[0-9]*')
OUT=build; rm -rf $OUT; mkdir -p $OUT/gen $OUT/classes
aapt package -f -m -J $OUT/gen -M AndroidManifest.xml -S res -A assets -I $SDK -F $OUT/unsigned.apk
if ! javac -nowarn -Xlint:-options -source 8 -target 8 -encoding UTF-8 -bootclasspath $SDK -d $OUT/classes \
  $(find src $OUT/gen -name '*.java') > $OUT/javac.log 2>&1; then
  grep -v '^warning\|^Note:\|^1 warning\|^Picked up' $OUT/javac.log; echo "ОШИБКА КОМПИЛЯЦИИ"; exit 1
fi
test -f $OUT/classes/media/savransky/station/MainActivity.class
dalvik-exchange --dex --min-sdk-version=21 --output=$OUT/classes.dex $OUT/classes
(cd $OUT && zip -q -j unsigned.apk classes.dex)
zipalign -f 4 $OUT/unsigned.apk $OUT/aligned.apk
[ -f keys/release.jks ] || { mkdir -p keys; keytool -genkeypair -keystore keys/release.jks -alias station -keyalg RSA -keysize 2048 -validity 20000 \
   -storepass "$(cat keys/pass 2>/dev/null || (openssl rand -hex 16 | tee keys/pass))" -dname "CN=Savransky Media Station, O=Savransky Media" >/dev/null 2>&1; }
apksigner sign --ks keys/release.jks --ks-pass file:keys/pass --ks-key-alias station --out $OUT/media-station.apk $OUT/aligned.apk
apksigner verify $OUT/media-station.apk && echo "OK versionCode=$VC $(du -h $OUT/media-station.apk | cut -f1)"
