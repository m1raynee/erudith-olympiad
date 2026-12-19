@echo off
setlocal
cd /d "%~dp0"
if not exist runtime\bin\java.exe (
  echo Не найдена Java runtime: runtime\bin\java.exe
  pause
  exit /b 1
)
runtime\bin\java.exe -jar app\erudith-organizer.jar
if errorlevel 1 pause
