#!/usr/bin/env bash
set -euo pipefail
ROOT=$PWD
B=$ROOT/build/lwjgl
rm -rf "$B"; mkdir -p "$B/real" "$B/classes" "$B/test"
M=https://repo1.maven.org/maven2/org/lwjgl/lwjgl
curl -fL --retry 3 -o "$B/real/lwjgl.jar" "$M/lwjgl/2.9.3/lwjgl-2.9.3.jar"
curl -fL --retry 3 -o "$B/real/lwjgl_util.jar" "$M/lwjgl_util/2.9.3/lwjgl_util-2.9.3.jar"
ls -l "$B/real"
python3 tools/gen_lwjgl.py --jar "$B/real/lwjgl.jar" --headers third_party/gl4es \
  --out-java "$B/gen" --out-c app/src/main/cpp/gl_gen.c --report "$B/report.txt"
CP="$B/real/lwjgl.jar:$B/real/lwjgl_util.jar"
javac --release 8 -encoding UTF-8 -nowarn -cp "$CP" -d "$B/classes" $(find "$B/gen" jvm-lwjgl -name '*.java')
jar cf app/src/main/assets/glossy-lwjgl.jar -C "$B/classes" .
cp "$B/real/lwjgl.jar" app/src/main/assets/lwjgl.jar
cp "$B/real/lwjgl_util.jar" app/src/main/assets/lwjgl_util.jar
javac --release 8 -encoding UTF-8 -nowarn -cp "$B/classes:$CP" -d "$B/test" jvm-test/*.java
jar cf app/src/main/assets/hello.jar -C "$B/test" .
echo "=== coverage report (stubs = GL calls not bound) ==="
head -n 150 "$B/report.txt"
