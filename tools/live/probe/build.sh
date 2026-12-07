#!/usr/bin/env bash
# Builds the throw-away diagnostic plugin used by the live suites (NOT part of the shipped jar).
#
#   dev.probe.Probe logs what the server *really* reports for attacks, interactions and projectile
#   launches, and injects a synthetic skin property via /addskin so the clone skin path can be
#   exercised on an offline-mode server (offline servers carry no Mojang textures).
#
# Usage: ./build.sh   ->  probe/probe.jar, drop it into <server>/plugins/
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"
JAVA_BIN="${JAVA:-java}"
OUT="$HERE/out"

CP="$(ls "$ROOT"/libs/*.jar | grep -v ecj.jar | tr '\n' ':')"
rm -rf "$OUT" "$HERE/probe.jar"
mkdir -p "$OUT/classes"

"$JAVA_BIN" -cp "$ROOT/libs/ecj.jar" org.eclipse.jdt.internal.compiler.batch.Main \
    -source 21 -target 21 -nowarn -proceedOnError \
    -cp "$CP" \
    -d "$OUT/classes" \
    "$HERE/src/dev/probe/Probe.java"


cp "$HERE/plugin.yml" "$OUT/classes/"
python3 - "$OUT/classes" "$HERE/probe.jar" <<'PY'
import os, sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as z:
    for base, _dirs, files in os.walk(src):
        for f in sorted(files):
            full = os.path.join(base, f)
            z.write(full, os.path.relpath(full, src))
print("built", dst)
PY
