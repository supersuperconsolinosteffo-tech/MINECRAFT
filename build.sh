#!/usr/bin/env bash
# ---------------------------------------------------------------------------------------------
#  Offline build for Mace Roulette.
#
#  This repository ships the compile-time API jars in ./libs (Paper 1.21.4 API + its transitive
#  Adventure/Guava jars + the Eclipse ECJ compiler), so the plugin can be built without Maven or
#  Gradle network access. On a normal machine you can equally use `mvn package` (see pom.xml).
#
#  Usage:  ./build.sh            compile + package
#          ./build.sh clean      remove build output
# ---------------------------------------------------------------------------------------------
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
VERSION="1.2.5"
OUT="$ROOT/build"
CLASSES="$OUT/classes"
JAR="$ROOT/dist/MaceRoulette-$VERSION.jar"

if [ "${1:-}" = "clean" ]; then
    rm -rf "$OUT" "$JAR"
    echo "cleaned"
    exit 0
fi

JAVA_BIN="${JAVA:-java}"
if ! command -v "$JAVA_BIN" >/dev/null 2>&1; then
    echo "error: java not found (Paper 1.21.4 needs Java 21)" >&2
    exit 1
fi

CP="$(ls "$ROOT"/libs/*.jar | grep -v ecj.jar | tr '\n' ':')"
rm -rf "$CLASSES"
mkdir -p "$CLASSES" "$ROOT/dist"

echo "== compiling $(find "$ROOT/src/main/java" "$ROOT/network-common/src/main/java" -name '*.java' | wc -l) source files with ECJ 3.37 (Java 21) =="
LOG="$OUT/compile.log"
mkdir -p "$OUT"
set +e
"$JAVA_BIN" -cp "$ROOT/libs/ecj.jar" org.eclipse.jdt.internal.compiler.batch.Main \
    -source 21 -target 21 \
    -classpath "$CP" \
    -d "$CLASSES" \
    $(find "$ROOT/src/main/java" "$ROOT/network-common/src/main/java" -name '*.java' | sort) > "$LOG" 2>&1
ECJ_STATUS=$?
set -e
if [ $ECJ_STATUS -ne 0 ] || grep -q "ERROR in" "$LOG"; then
    echo "compilation failed; compiler diagnostics follow:" >&2
    grep -A3 "ERROR in" "$LOG" | head -160 >&2
    exit 1
fi
if grep -q "WARNING in" "$LOG"; then
    echo "-- warnings --"
    grep -B1 -A2 "WARNING in" "$LOG" | head -60
fi
echo "   compiled $(find "$CLASSES" -name '*.class' | wc -l) classes"

echo "== packaging Paper role artifacts =="
python3 "$ROOT/tools/package_jar.py" "$CLASSES" "$ROOT/src/main/resources" "$JAR" "$VERSION" standalone
python3 "$ROOT/tools/package_jar.py" "$CLASSES" "$ROOT/src/main/resources" \
    "$ROOT/dist/MaceRoulette-Backend-$VERSION.jar" "$VERSION" backend
python3 "$ROOT/tools/package_jar.py" "$CLASSES" "$ROOT/src/main/resources" \
    "$ROOT/dist/MaceRoulette-Frontend-$VERSION.jar" "$VERSION" frontend

python3 "$ROOT/tools/create_role_configs.py" "$ROOT/src/main/resources/config.yml" "$ROOT/dist"

echo "== verifying Paper role artifacts =="
for role_jar in "$JAR" "$ROOT/dist/MaceRoulette-Backend-$VERSION.jar" "$ROOT/dist/MaceRoulette-Frontend-$VERSION.jar"; do
    python3 "$ROOT/tools/verify_jar.py" "$role_jar" dev.maceroulette.MaceRoulettePlugin
    echo "   $role_jar ($(du -h "$role_jar" | cut -f1))"
done
(cd "$ROOT/dist" && sha256sum MaceRoulette-*.jar > SHA256SUMS)
