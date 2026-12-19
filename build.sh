#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p build/test-classes build/organizer-classes
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src/main/java \
  -d build/test-classes src/main/java/erudith/Main.java src/main/java/erudith/QuestionPack.java
jar cfe build/erudith-test.jar erudith.Main -C build/test-classes .
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src/main/java \
  -d build/organizer-classes src/main/java/erudith/OrganizerMain.java src/main/java/erudith/QuestionPack.java
jar cfe build/erudith-organizer.jar erudith.OrganizerMain -C build/organizer-classes .
echo "Built build/erudith-test.jar and build/erudith-organizer.jar"
