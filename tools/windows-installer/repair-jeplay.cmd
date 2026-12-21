@echo off
call "%~dp0START.cmd" -Repair %*
exit /b %ERRORLEVEL%
