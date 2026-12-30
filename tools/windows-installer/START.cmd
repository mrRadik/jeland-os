@echo off
setlocal EnableExtensions
chcp 65001 >nul
set "JELAND_APK="
if /i "%~x1"==".apk" set "JELAND_APK=%~f1"
cd /d "%~dp0"
if defined JELAND_APK (
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0windows-setup.ps1" -ApkPath "%JELAND_APK%" -Serial "%~2"
) else (
    powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0windows-setup.ps1" -Serial "%~1"
)
set "JELAND_RESULT=%ERRORLEVEL%"
echo.
pause
exit /b %JELAND_RESULT%
