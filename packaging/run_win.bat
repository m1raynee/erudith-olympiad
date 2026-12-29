@echo off
setlocal
cd /d "%~dp0"
set "JAVA=runtime\bin\java.exe"
if not exist "%JAVA%" (
  where java >nul 2>nul
  if errorlevel 1 (
    echo Не найдена приложенная JRE или команда java в PATH.
    pause
    exit /b 1
  )
  set "JAVA=java"
)
"%JAVA%" -jar app\erudith-test.jar
if errorlevel 1 pause
