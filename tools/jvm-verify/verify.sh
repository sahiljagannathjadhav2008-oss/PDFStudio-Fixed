#!/bin/bash
# Desktop-JVM verification of the PDF-logic part of the engine against Apache PDFBox 2.0.x (Ubuntu package).
# PdfBox-Android is a port of PDFBox, so this runs the same logic with `com.tom_roush.pdfbox` renamed to `org.apache.pdfbox`.
# It does NOT compile or run any Android code (platform/, Compose UI, Robolectric) and is not a substitute for CI or a device.
# Usage: tools/jvm-verify/verify.sh [TestClass ...]   (needs: kotlinc on PATH, libpdfbox2-java libfontbox2-java junit4 packages)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
W="${JVM_VERIFY_WORK:-/tmp/jvm-verify}"
rm -rf "$W" && mkdir -p "$W/src/main" "$W/src/test" "$W/out"
CP=""; for j in pdfbox2 fontbox2 commons-logging junit4 hamcrest-core preflight xmpbox jempbox2 pdfbox2-tools javax.activation jaxb-api; do [ -f /usr/share/java/$j.jar ] && CP="$CP:/usr/share/java/$j.jar"; done; CP="${CP#:}"
copy_shim() { # src dst
  mkdir -p "$2"
  (cd "$1" && find . -name '*.kt' ! -path '*/platform/*' ! -path './android/*' ! -name 'Robolectric*Test.kt' ! -name 'TestEnv.kt' ! -name '*Android*' -print0) | while IFS= read -r -d '' f; do
    mkdir -p "$2/$(dirname "$f")"
    sed -e 's/com\.tom_roush\.pdfbox/org.apache.pdfbox/g' -e 's/com\.tom_roush\.fontbox/org.apache.fontbox/g' "$1/$f" > "$2/$f"
  done
}
copy_shim "$ROOT/engine/src/main/kotlin" "$W/src/main"
copy_shim "$ROOT/engine/src/test/kotlin" "$W/src/test"
mkdir -p "$W/src/test/env" && cp "$ROOT/tools/jvm-verify/TestEnv.kt" "$W/src/test/env/"
# android.graphics stand-ins (AWT-backed) so Bitmap/Canvas-based test fixtures compile and really rasterise on the desktop JVM
cp -r "$ROOT/tools/jvm-verify/shim/." "$W/src/test/env/"
[ -d "$ROOT/tools/jvm-verify/extra" ] && cp -r "$ROOT/tools/jvm-verify/extra/." "$W/src/test/env/" || true
RES="$ROOT/engine/src/test/resources"
find "$W/src" -name '*.kt' > "$W/files.txt"
echo "== compiling $(wc -l < "$W/files.txt") Kotlin files against PDFBox $(basename "$(readlink -f /usr/share/java/pdfbox2.jar)")"
kotlinc -nowarn -cp "$CP" @"$W/files.txt" -d "$W/out" 2>&1 | grep -v "^warning" || true
if [ $# -gt 0 ]; then CLASSES="$*"; else
  CLASSES=$(cd "$W/src/test" && grep -rlE '@Test|class Desktop' --include='*.kt' . | xargs grep -hE '^(open )?class [A-Za-z0-9_]+' | sed -E 's/^(open )?class ([A-Za-z0-9_]+).*/com.sahiljadhav.pdfstudio.engine.\2/' | sort -u | tr '\n' ' ')
fi
echo "== running: $CLASSES"
java -Djava.awt.headless=true -Dpdfa.assets="$ROOT/app/src/main/assets/pdfa" -cp "$W/out:$RES:$(dirname "$(command -v kotlinc)")/../lib/kotlin-stdlib.jar:$CP" org.junit.runner.JUnitCore $CLASSES 2>&1 | grep -vE "^\s+at (org\.junit|java\.base|jdk\.internal|sun\.)|^(WARNING|SEVERE|INFO):|^[A-Z][a-z]{2} [0-9]{2}, [0-9]{4} " | head -${VERIFY_LINES:-80}
