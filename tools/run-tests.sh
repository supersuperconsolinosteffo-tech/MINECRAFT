#!/usr/bin/env bash
# Compiles and runs the server independent test suite (no server required).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAVA_BIN="${JAVA:-java}"
CP="$(ls "$ROOT"/libs/*.jar | grep -v ecj.jar | tr '\n' ':')"
OUT="$ROOT/build/test-classes"

rm -rf "$OUT"
mkdir -p "$OUT"

echo "== compiling tests =="
"$JAVA_BIN" -cp "$ROOT/libs/ecj.jar" org.eclipse.jdt.internal.compiler.batch.Main \
    -source 21 -target 21 \
    -classpath "$CP:$ROOT/build/classes" \
    -d "$OUT" \
    $(find "$ROOT/src/test/java" -name '*.java' | sort)

echo "== running tests =="
"$JAVA_BIN" -cp "$OUT:$ROOT/build/classes:$CP" dev.maceroulette.test.Tests
