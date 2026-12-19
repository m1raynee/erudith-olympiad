@echo off
setlocal
cd /d "%~dp0"
if not exist build\test-classes mkdir build\test-classes
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src\main\java -d build\test-classes src\main\java\erudith\Main.java src\main\java\erudith\QuestionPack.java
if errorlevel 1 exit /b 1
jar cfe build\erudith-test.jar erudith.Main -C build\test-classes .
if errorlevel 1 exit /b 1
if not exist build\organizer-classes mkdir build\organizer-classes
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -sourcepath src\main\java -d build\organizer-classes src\main\java\erudith\OrganizerMain.java src\main\java\erudith\QuestionPack.java
if errorlevel 1 exit /b 1
jar cfe build\erudith-organizer.jar erudith.OrganizerMain -C build\organizer-classes .
if errorlevel 1 exit /b 1
echo Built build\erudith-test.jar and build\erudith-organizer.jar
