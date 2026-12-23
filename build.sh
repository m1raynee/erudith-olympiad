#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p build/test-classes build/organizer-classes
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src/main/java \
  -d build/test-classes src/main/java/erudith/Main.java src/main/java/erudith/QuestionPack.java
mkdir -p build/test-classes/resources
rm -f build/test-classes/resources/class
cp resources/department.txt resources/school.txt resources/welcome.txt build/test-classes/resources/
jar cfe build/erudith-test.jar erudith.Main -C build/test-classes .
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src/main/java \
  -d build/organizer-classes src/main/java/erudith/OrganizerMain.java src/main/java/erudith/QuestionPack.java
mkdir -p build/organizer-classes/resources
rm -f build/organizer-classes/resources/class
cp resources/department.txt resources/school.txt resources/welcome.txt build/organizer-classes/resources/
jar cfe build/erudith-organizer.jar erudith.OrganizerMain -C build/organizer-classes .
echo "Built build/erudith-test.jar and build/erudith-organizer.jar"
