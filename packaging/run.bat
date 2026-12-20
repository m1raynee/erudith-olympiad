@echo off
setlocal
cd /d "%~dp0"
where java >nul 2>nul
if errorlevel 1 (
  echo Java не найдена. Установите JRE и проверьте PATH.
  pause
  exit /b 1
)
java -jar app\erudith-test.jar
if errorlevel 1 pause
