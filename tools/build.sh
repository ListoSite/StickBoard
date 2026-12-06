#!/bin/bash
# Compila o StickTag sem Gradle (aapt + javac + dx + apksigner).
# Precisa dos pacotes Ubuntu: aapt apksigner dalvik-exchange android-sdk-platform-23 zipalign openjdk
set -e
P="$(cd "$(dirname "$0")/.." && pwd)"; B="$P/build"
SDK=/usr/lib/android-sdk
DX=$SDK/build-tools/debian/dx
# 7.0: o android.jar da API 30 (o do Ubuntu é da API 23) — precisa dele para o serviço de captura
# (foregroundServiceType), o mosaico das definições rápidas e o canTakeScreenshot.
JAR30_SHA=ffb9f6f7bb313642d8c4abf28566af829405e370ad9151e2258811a514b8bbb6
JAR="$P/tools/.cache/android-30.jar"
if [ ! -f "$JAR" ] || [ "$(sha256sum "$JAR" | cut -d' ' -f1)" != "$JAR30_SHA" ]; then
  mkdir -p "$P/tools/.cache"
  curl -sSL --retry 3 -o "$JAR" https://raw.githubusercontent.com/Sable/android-platforms/master/android-30/android.jar
  [ "$(sha256sum "$JAR" | cut -d' ' -f1)" = "$JAR30_SHA" ] || { echo "android-30.jar com o código errado"; exit 1; }
fi
rm -rf "$B"; mkdir -p "$B/gen" "$B/classes"
aapt package -f -M "$P/AndroidManifest.xml" -S "$P/res" -A "$P/assets" -I "$JAR" -J "$B/gen" -F "$B/app.unaligned.apk" -0 json
javac -encoding UTF-8 -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$JAR" -classpath "$JAR" -d "$B/classes" $(find "$P/src" "$B/gen" -name '*.java')
"$DX" --dex --min-sdk-version=21 --output="$B/classes.dex" "$B/classes"
(cd "$B" && aapt add app.unaligned.apk classes.dex >/dev/null)
zipalign -f -p 4 "$B/app.unaligned.apk" "$B/app.aligned.apk"
apksigner sign --ks "$P/signing/sticktag.keystore" --ks-pass pass:sticktag --key-pass pass:sticktag --ks-key-alias sticktag --out "$B/StickTag.apk" "$B/app.aligned.apk"
apksigner verify "$B/StickTag.apk"
ls -la "$B/StickTag.apk"
