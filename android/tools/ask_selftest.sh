#!/usr/bin/env bash
# Runs PREGUNTAR's pure classes (AskSafetyRules, AskIntents, AskSayings, AskRss, AskForecast) on a plain JVM.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi
SRC="src/org/avotuga/os"
OUT="build/ask-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 --release 11 -d "$OUT" \
  "$SRC/AskSafetyRules.java" "$SRC/AskIntents.java" "$SRC/AskSayings.java" "$SRC/AskRss.java" \
  "$SRC/AskForecast.java" tools/AskSelfTest.java
java -cp "$OUT" pt.avotuga.os.AskSelfTest
