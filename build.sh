#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p build/classes
find src/main/java -name '*.java' -print > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d build/classes @build/sources.txt
jar cfe build/erudith-olympiad.jar erudith.Main -C build/classes .
echo "Built build/erudith-olympiad.jar"
