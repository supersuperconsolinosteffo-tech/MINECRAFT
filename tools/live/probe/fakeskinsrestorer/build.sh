#!/usr/bin/env bash
# Builds the throw-away stand-in "SkinsRestorer" plugin used by the live skin tests.
#
# It is NOT part of the shipped jar and must never be installed on a real server: it exists only so
# the optional integration can be exercised on a host that cannot download the real plugin.
# Installing the real SkinsRestorer (softdepend) is what production servers do.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../../.." && pwd)"
JAVA_BIN="${JAVA:-java}"
OUT="$HERE/out"

CP="$(ls "$ROOT"/libs/*.jar | grep -v ecj.jar | tr '\n' ':')"
rm -rf "$OUT" "$HERE/fake-skinsrestorer.jar"
mkdir -p "$OUT/classes"

"$JAVA_BIN" -cp "$ROOT/libs/ecj.jar" org.eclipse.jdt.internal.compiler.batch.Main \
    -source 21 -target 21 -nowarn -proceedOnError \
    -cp "$CP" \
    -d "$OUT/classes" \
    $(find "$HERE/src" -name '*.java' | sort)

cp "$HERE/plugin.yml" "$OUT/classes/"
python3 - "$OUT/classes" "$HERE/fake-skinsrestorer.jar" <<'PY'
import os, sys, zipfile
src, dst = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as z:
    for base, _dirs, files in os.walk(src):
        for f in sorted(files):
            full = os.path.join(base, f)
            z.write(full, os.path.relpath(full, src))
print("built", dst)
PY
