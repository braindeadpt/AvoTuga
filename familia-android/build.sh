#!/usr/bin/env bash
# Build familia.apk (AvôTuga Familia for Android) without Gradle in a couple of seconds.
# Plain Java + Android framework. minSdkVersion 26 (Android 8) up to targetSdkVersion 36 (Android 16).
set -euo pipefail
cd "$(dirname "$0")"

BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"  # /opt/homebrew (Apple Silicon) or /usr/local (Intel)
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$BREW/bin:$PATH"
fi

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$BREW/share/android-commandlinetools}}"
BT="$SDK/build-tools/35.0.0"
# Windows (Git Bash/MSYS): d8 and apksigner are .bat, not bare binaries.
EXT=""
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) EXT=".bat";; esac
JAR="$SDK/platforms/android-36/android.jar"
KS="keystore/familia.jks"
PASS_FILE="keystore/familia.pass"
OUT="familia.apk"
# DEV_LOCAL=1: development variant that may use plain http ONLY to the local Supabase stack
# (10.0.2.2 from the emulator, 127.0.0.1 / localhost over adb reverse). The normal build never
# carries it: the manifest and network config below are generated under build/ for this variant.
DEV_LOCAL="${DEV_LOCAL:-0}"
[ "$DEV_LOCAL" = "1" ] && OUT="familia-dev.apk"

[ -f "$JAR" ] || { echo "missing $JAR" >&2; exit 1; }
[ -x "$BT/aapt2" ] || { echo "missing $BT (build-tools 35.0.0)" >&2; exit 1; }

# Signing key: this app's own, created on the first build. Its password lives next to it in
# keystore/familia.pass (the keystore/ folder is git-ignored). Keep both: every update must be
# signed with the same key or Android refuses to install it over the old one.
# FAMILIA_KS_PASS in the environment overrides the file.
if [ -z "${FAMILIA_KS_PASS:-}" ]; then
  if [ -f "$PASS_FILE" ]; then
    FAMILIA_KS_PASS="$(head -n 1 "$PASS_FILE" | tr -d '\r\n')"
  fi
fi
if [ -z "${FAMILIA_KS_PASS:-}" ]; then
  if [ -f "$KS" ]; then
    echo "familia-android/$KS exists but its password is missing." >&2
    echo "Put it back in familia-android/$PASS_FILE (one line) or export FAMILIA_KS_PASS." >&2
    echo "Do not delete the keystore: phones with this app only accept updates signed with it." >&2
    exit 1
  fi
  mkdir -p keystore
  chmod 700 keystore
  FAMILIA_KS_PASS="$(openssl rand -hex 16)"
  (umask 077 && printf '%s\n' "$FAMILIA_KS_PASS" > "$PASS_FILE")
  chmod 600 "$PASS_FILE"
  echo "New signing password saved in familia-android/$PASS_FILE (git-ignored, back it up)."
fi
export FAMILIA_KS_PASS
if [ ! -f "$KS" ]; then
  mkdir -p keystore
  keytool -genkeypair -keystore "$KS" -alias familia -keyalg RSA -keysize 3072 -validity 10000 \
    -storepass:env FAMILIA_KS_PASS -keypass:env FAMILIA_KS_PASS -dname "CN=AvôTuga Familia" >/dev/null
  chmod 600 "$KS"
  echo "New signing key: familia-android/$KS (back it up, never commit it)."
fi

rm -rf build && mkdir -p build/gen build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
MANIFEST="AndroidManifest.xml"
RES_ZIPS=(build/res.zip)
if [ "$DEV_LOCAL" = "1" ]; then
  mkdir -p build/dev-res/xml
  cat > build/dev-res/xml/dev_network_config.xml <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">10.0.2.2</domain>
        <domain includeSubdomains="false">127.0.0.1</domain>
        <domain includeSubdomains="false">localhost</domain>
    </domain-config>
</network-security-config>
XML
  "$BT/aapt2" compile --dir build/dev-res -o build/dev-res.zip
  RES_ZIPS+=(build/dev-res.zip)
  MANIFEST="build/AndroidManifest.dev.xml"
  sed 's|android:usesCleartextTraffic="false"|android:usesCleartextTraffic="false"\
        android:networkSecurityConfig="@xml/dev_network_config"|' AndroidManifest.xml > "$MANIFEST"
  grep -q 'networkSecurityConfig' "$MANIFEST" || { echo "DEV_LOCAL: could not patch the manifest" >&2; exit 1; }
  echo "DEV_LOCAL=1: http allowed only to 10.0.2.2, 127.0.0.1 and localhost."
fi
"$BT/aapt2" link -I "$JAR" --manifest "$MANIFEST" --java build/gen \
  --min-sdk-version 26 --target-sdk-version 36 -o build/unsigned.apk "${RES_ZIPS[@]}"
javac -encoding UTF-8 -Xlint:all -Xlint:-options -Xlint:-deprecation --release 11 -classpath "$JAR" \
  -d build/classes $(find src build/gen -name '*.java')
"$BT/d8$EXT" --release --min-api 26 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
cp build/unsigned.apk build/with-dex.apk
python3 -c "import zipfile; zipfile.ZipFile('build/with-dex.apk','a').write('build/dex/classes.dex','classes.dex')"
"$BT/zipalign" -p -f 4 build/with-dex.apk build/aligned.apk
"$BT/apksigner$EXT" sign --ks "$KS" --ks-key-alias familia --ks-pass env:FAMILIA_KS_PASS \
  --key-pass env:FAMILIA_KS_PASS --out "$OUT" build/aligned.apk
"$BT/apksigner$EXT" verify "$OUT" && echo "BUILT $(pwd)/$OUT ($(du -h "$OUT" | cut -f1))"
