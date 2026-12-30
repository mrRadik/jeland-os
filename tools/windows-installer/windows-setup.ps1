#requires -version 5.1
[CmdletBinding()]
param([string]$Serial,[string]$ApkPath,[switch]$LibraryOnly)
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'engine/ApkMetadata.ps1')

function Invoke-WindowsSetupChild([string]$Root,[string]$Script,[string[]]$Arguments) {
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $Root $Script) @Arguments | Out-Host
    return $LASTEXITCODE
}

function Invoke-WindowsSetupAction([string]$Root,[string]$Choice,[string]$Serial,[string]$ApkPath) {
    if($Choice -notin @('1','2','3','4','5','6')){throw 'Нет такого пункта меню.'}
    $code=Invoke-WindowsSetupChild -Root $Root -Script 'install.ps1' -Arguments @('-VerifyOnly')
    if($code -ne 0){Write-Host 'Комплект повреждён или распакован не полностью. Действие отменено.' -ForegroundColor Red;return $code}
    $arguments=@()
    if($Serial){$arguments+=@('-Serial',$Serial)}
    switch($Choice) {
        '1' {$scriptName='install.ps1'}
        '2' {$scriptName='install-strelka.ps1'}
        '3' {$scriptName='configure-updates.ps1';$arguments+=@('-Mode','allow','-Yes')}
        '4' {$scriptName='install-jeplay.ps1'}
        '5' {$scriptName='install-jeplay.ps1';$arguments+='-Repair'}
        '6' {
            if(-not $ApkPath){$ApkPath=Read-Host 'Укажите путь к APK (можно перетащить файл в это окно)'}
            $ApkPath=([string]$ApkPath).Trim().Trim('"')
            if(-not $ApkPath){return 2}
            $apk=Read-JelandApkInfo $ApkPath
            $scriptName=switch -CaseSensitive ($apk.Package) {
                'ru.jeland.os' {'install.ps1'}
                'com.ivolk.StrelkaGPS' {'install-strelka.ps1'}
                'ru.jeplay.app' {'install-jeplay.ps1'}
                'ru.jeplay.app.jeland' {'install-jeplay.ps1'}
                'ru.jeplay.app.jeland.ui' {'install-jeplay.ps1'}
                default {'engine/Install-APK.ps1'}
            }
            $arguments+=@('-ApkPath',$apk.Path)
        }
    }
    return (Invoke-WindowsSetupChild -Root $Root -Script $scriptName -Arguments $arguments)
}

function Start-JelandWindowsSetup([string]$Root,[string]$Serial) {
    while($true) {
        Write-Host ''
        Write-Host 'Jeland OS — установка и настройка' -ForegroundColor Cyan
        Write-Host '1 — Установить / обновить Jeland OS'
        Write-Host '2 — Установить / обновить Стрелку и выдать права'
        Write-Host '3 — Подключить альтернативный вариант установки обновлений'
        Write-Host '4 — Установить / обновить JePlay'
        Write-Host '5 — Восстановить права установленного JePlay'
        Write-Host '6 — Установить APK из файла'
        Write-Host '0 — Выход'
        $selection=Read-Host 'Выберите пункт'
        if($null -eq $selection){return}
        $choice=$selection.Trim()
        if($choice -eq '0'){return}
        if($choice -notmatch '^[1-6]$'){Write-Host 'Выберите пункт от 1 до 6 или 0.' -ForegroundColor Yellow;continue}
        try {
            $code=Invoke-WindowsSetupAction -Root $Root -Choice $choice -Serial $Serial
            if($code -eq 3){Write-Host 'Результат установки неизвестен. Проверьте версии на ГУ и журнал перед повтором.' -ForegroundColor Yellow}
            elseif($code -ne 0){Write-Host ('Действие завершено с кодом '+$code+'. Проверьте сообщение выше и папку logs.') -ForegroundColor Yellow}
        }catch {Write-Host $_.Exception.Message -ForegroundColor Red}
    }
}

if($LibraryOnly){return}
if($ApkPath) {
    try {exit (Invoke-WindowsSetupAction -Root $PSScriptRoot -Choice '6' -Serial $Serial -ApkPath $ApkPath)}
    catch {Write-Host $_.Exception.Message -ForegroundColor Red;exit 1}
}
Start-JelandWindowsSetup -Root $PSScriptRoot -Serial $Serial
