#!/usr/bin/env bash
# Runs the family photo sync rules (FamilyPhotoRules) on a plain JVM. The rules are compiled
# without android.jar, so any Android type creeping into them fails this script.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
OUT="build/family-photo-rules-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -Xlint:all -Werror -d "$OUT" \
  src/org/avotuga/os/FamilyPhotoRules.java tools/FamilyPhotoRulesSelfTest.java
java -cp "$OUT" pt.avotuga.os.FamilyPhotoRulesSelfTest
