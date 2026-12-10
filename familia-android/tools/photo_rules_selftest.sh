#!/usr/bin/env bash
# Runs the pure photo sync code of familia-android (PhotoRules, PhotoJob, PhotoHttp, PhotoCopy) on a plain
# JVM: paths, sender names, answer mapping, supersede, the job steps against a fake cloud, the
# sweep plan, the cross-device merge and the HTTP download rules against a local server.
set -euo pipefail
cd "$(dirname "$0")/.."
BREW="$(brew --prefix 2>/dev/null || echo /opt/homebrew)"
if [ -d "$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home" ]; then
  export JAVA_HOME="$BREW/opt/openjdk/libexec/openjdk.jdk/Contents/Home"
  export PATH="$JAVA_HOME/bin:$PATH"
fi

# Only the outbox code may name the cloud photo columns; the model keeps "photo_object" and never
# sends a photo column in payload() (a rebuild would wipe a photo set from another device).
if grep -nE 'photo_url|pillbox_photo_url' src/org/avotuga/familia/Models.java; then
  echo "FAILED: Models.java names a cloud photo column" >&2
  exit 1
fi
echo "grep ok: Models.java names no cloud photo column"

OUT="build/photo-selftest"
rm -rf "$OUT" && mkdir -p "$OUT"
javac -encoding UTF-8 -Xlint:all --release 11 -d "$OUT" \
  src/org/avotuga/familia/PhotoRules.java src/org/avotuga/familia/PhotoJob.java \
  src/org/avotuga/familia/PhotoHttp.java src/org/avotuga/familia/PhotoCopy.java tools/PhotoRulesSelfTest.java
java -ea -cp "$OUT" pt.avotuga.familia.PhotoRulesSelfTest
