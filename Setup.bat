@echo off
setlocal
cd /d "%~dp0"
set "ARGS=%*"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0setup.ps1" %*
set "RC=%ERRORLEVEL%"
if "%ARGS%"=="" pause
exit /b %RC%
