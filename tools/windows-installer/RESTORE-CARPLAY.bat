@echo off
setlocal EnableExtensions DisableDelayedExpansion
chcp 65001 >nul
pushd "%~dp0" || exit /b 1
set "PACKAGE=com.desaysv.vehicle.carplayapp"
set "ANDROID_SERIAL="
set "ADB=adb.exe"
if exist "tools\adb.exe" set "ADB=tools\adb.exe"
echo Восстановление штатного CarPlay для пользователя Android 0
echo.
"%ADB%" version >nul 2>&1
if errorlevel 1 goto missing_adb
"%ADB%" get-state
if errorlevel 1 goto no_device
call :listed -e
if not errorlevel 1 goto already_enabled
call :listed -d
if not errorlevel 1 goto enable
call :listed -s -u
if errorlevel 1 goto not_found
echo Возвращаем системное приложение из прошивки ГУ...
"%ADB%" shell cmd package install-existing --user 0 %PACKAGE%
call :listed
if errorlevel 1 goto failed

:enable
echo Включаем штатный CarPlay...
"%ADB%" shell pm enable --user 0 %PACKAGE%
call :listed -e
if errorlevel 1 goto failed
echo Штатный CarPlay восстановлен. Если значок ещё не появился, перезапустите ГУ.
goto success

:already_enabled
echo Штатный CarPlay уже включён.
:success
popd
pause
exit /b 0

:listed
"%ADB%" shell pm list packages --user 0 %* %PACKAGE% | "%SystemRoot%\System32\findstr.exe" /L /X /C:"package:%PACKAGE%" >nul
exit /b %errorlevel%

:missing_adb
echo ADB не найден. Распакуйте весь комплект и запустите батник рядом с папкой tools.
goto failed
:no_device
echo Подключите одно ГУ через USB, включите ADB и подтвердите доступ на экране.
goto failed
:not_found
echo Системный пакет %PACKAGE% не найден или недоступен для проверки.
:failed
echo Android не подтвердил восстановление штатного CarPlay.
popd
pause
exit /b 1
