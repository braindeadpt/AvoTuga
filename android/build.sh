#!/usr/bin/env bash
# Build avotuga.apk (AvôTuga) without Gradle in ~1.5 seconds.
# Compatible with minSdkVersion 28 (Android 9) up to targetSdkVersion 36 (Android 16).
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
ENV_FILE="../.env"
KS="keystore/avotuga.jks"
PHOTO="../assets/foto_familia.jpg"

[ -f "$JAR" ] || { echo "missing $JAR"; exit 1; }

if [ ! -f "$PHOTO" ]; then
  mkdir -p ../assets
  python3 -c '
from PIL import Image
img = Image.new("RGB", (1080, 720), (15, 23, 42))
img.save("../assets/foto_familia.jpg", "JPEG", quality=90)
'
fi

# Signing key: your own, created on the first build. Its password lives in ../.env
# (AVOTUGA_KS_PASS, git-ignored). Keep both: updates must be signed with the same key.
AVOTUGA_KS_PASS="${AVOTUGA_KS_PASS:-$(grep '^AVOTUGA_KS_PASS=.' "$ENV_FILE" 2>/dev/null | tail -n 1 | cut -d= -f2- | tr -d '\r' || true)}"
if [ -z "$AVOTUGA_KS_PASS" ]; then
  if [ -f "$KS" ]; then
    echo "android/$KS exists but .env has no AVOTUGA_KS_PASS. Put its password back in .env." >&2
    exit 1
  fi
  AVOTUGA_KS_PASS="$(openssl rand -hex 16)"
  if grep -q '^AVOTUGA_KS_PASS=' "$ENV_FILE" 2>/dev/null; then
    sed -i.bak "s/^AVOTUGA_KS_PASS=.*/AVOTUGA_KS_PASS=$AVOTUGA_KS_PASS/" "$ENV_FILE" && rm -f "$ENV_FILE.bak"
  else
    if [ -s "$ENV_FILE" ] && [ -n "$(tail -c 1 "$ENV_FILE")" ]; then echo >> "$ENV_FILE"; fi
    printf 'AVOTUGA_KS_PASS=%s\n' "$AVOTUGA_KS_PASS" >> "$ENV_FILE"
  fi
  echo "New signing password saved in .env (AVOTUGA_KS_PASS)."
fi
export AVOTUGA_KS_PASS
if [ ! -f "$KS" ]; then
  mkdir -p keystore
  keytool -genkeypair -keystore "$KS" -alias avotuga -keyalg RSA -keysize 3072 -validity 10000 \
    -storepass:env AVOTUGA_KS_PASS -keypass:env AVOTUGA_KS_PASS -dname "CN=AvôTuga" >/dev/null
  echo "New signing key: android/$KS (back it up, never commit it)."
fi

rm -rf build && mkdir -p build/gen build/classes build/dex build/res-gen
python3 -I tools/make_assets.py "$PHOTO" build/res-gen

# DEV_LOCAL=1: development build for a local backend. Adds, only to a generated copy of the
# manifest, a network security config that allows plain http to the emulator host alias and
# loopback (nothing else) plus a dev_local flag the app reads. The normal build has neither.
MANIFEST=AndroidManifest.xml
DEV_RES=""
if [ "${DEV_LOCAL:-0}" = "1" ]; then
  mkdir -p build/res-dev/xml
  cat > build/res-dev/xml/network_security_dev.xml <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">10.0.2.2</domain>
        <domain includeSubdomains="false">127.0.0.1</domain>
        <domain includeSubdomains="false">localhost</domain>
    </domain-config>
</network-security-config>
XML
  python3 -I - AndroidManifest.xml build/AndroidManifest.xml <<'PY'
import re, sys
src, dst = sys.argv[1], sys.argv[2]
text = open(src, encoding="utf-8").read()
def add(m):
    tag = m.group(1)[:-1]
    return (tag + ' android:networkSecurityConfig="@xml/network_security_dev">\n'
            '        <meta-data android:name="dev_local" android:value="true" />')
out, n = re.subn(r"(<application\b[^>]*>)", add, text, count=1)
if n != 1:
    sys.exit("DEV_LOCAL: <application> tag not found")
open(dst, "w", encoding="utf-8").write(out)
PY
  "$BT/aapt2" compile --dir build/res-dev -o build/res-dev.zip
  MANIFEST=build/AndroidManifest.xml
  DEV_RES=build/res-dev.zip
  echo "DEV_LOCAL build: http allowed only to 10.0.2.2, 127.0.0.1 and localhost"
fi
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" compile --dir build/res-gen -o build/res-gen.zip
"$BT/aapt2" link -I "$JAR" --manifest "$MANIFEST" --java build/gen \
  --min-sdk-version 28 --target-sdk-version 36 -o build/unsigned.apk build/res.zip build/res-gen.zip $DEV_RES
javac -encoding UTF-8 -Xlint:all -Xlint:-options -Xlint:-deprecation --release 11 -classpath "$JAR" \
  -d build/classes $(find src build/gen -name '*.java')
(cd build/classes && jar cf ../classes.jar .)
"$BT/d8$EXT" --release --min-api 28 --lib "$JAR" --output build/dex build/classes.jar
cp build/unsigned.apk build/with-dex.apk
python3 -c "import zipfile; zipfile.ZipFile('build/with-dex.apk','a').write('build/dex/classes.dex','classes.dex')"
"$BT/zipalign" -p -f 4 build/with-dex.apk build/aligned.apk
"$BT/apksigner$EXT" sign --ks "$KS" --ks-key-alias avotuga --ks-pass env:AVOTUGA_KS_PASS \
  --key-pass env:AVOTUGA_KS_PASS --out avotuga.apk build/aligned.apk
"$BT/apksigner$EXT" verify avotuga.apk && echo "BUILT $(pwd)/avotuga.apk ($(du -h avotuga.apk | cut -f1))"
if [ "${DEV_LOCAL:-0}" = "1" ]; then
  # Never mistaken for a release build: the dev APK gets its own name.
  mv -f avotuga.apk avotuga-dev.apk && rm -f avotuga.apk.idsig
  echo "DEV_LOCAL APK: $(pwd)/avotuga-dev.apk"
fi
