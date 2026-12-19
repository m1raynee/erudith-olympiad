@echo off
setlocal
cd /d "%~dp0"
if not exist build\classes mkdir build\classes
if exist build\sources.txt del build\sources.txt
for /r src\main\java %%F in (*.java) do echo %%F>>build\sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d build\classes @build\sources.txt
if errorlevel 1 exit /b 1
jar cfe build\erudith-olympiad.jar erudith.Main -C build\classes .
if errorlevel 1 exit /b 1
echo Built build\erudith-olympiad.jar
