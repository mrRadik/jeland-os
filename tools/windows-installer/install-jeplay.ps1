#requires -version 5.1
[CmdletBinding(DefaultParameterSetName='Install')]
param(
    [Parameter(Position=0,ParameterSetName='Install')][string]$ApkPath,
    [Parameter(Mandatory,ParameterSetName='Repair')][switch]$Repair,
    [Parameter(ParameterSetName='Repair')][string]$Package,
    [Parameter(ParameterSetName='Install')][switch]$VerifyOnly,
    [string]$Serial,
    [switch]$Yes
)

$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'engine/AdbTools.ps1')
. (Join-Path $PSScriptRoot 'engine/ApkMetadata.ps1')
$official='ru.jeplay.app'
$testPackage='ru.jeplay.app.jeland'
$oemCarPlay='com.desaysv.vehicle.carplayapp'

function Invoke-JePlayAdb([string[]]$Arguments) {
    $result=Invoke-JelandAdb -Root $PSScriptRoot -Serial $Serial -Arguments $Arguments
    if($result.Code -ne 0 -or $result.TimedOut -or $result.Text -match '(?im)^\s*(error\b|.*exception\b|permission denied|unknown command|unknown option)') {
        throw ("Ошибка ADB ("+($Arguments -join ' ')+"): "+$result.Text)
    }
    return $result.Text
}

function Get-InstalledJePlay([switch]$EnabledOnly) {
    $query=@('shell','pm','list','packages','--user','0')
    if($EnabledOnly){$query+='-e'}
    $packages=(Invoke-JePlayAdb ($query+$official)) -split '\r?\n'
    foreach($candidate in @($official,$testPackage)) {
        if($packages -ccontains "package:$candidate"){$candidate}
    }
}

function Test-UsesPermission([string]$Dump,[string]$Permission) {
    $Dump -match ('(?m)^\s*'+[regex]::Escape($Permission)+'\s*$')
}

function Test-EnabledPackage([string]$Name) {
    ((Invoke-JePlayAdb @('shell','pm','list','packages','--user','0','-e',$Name)) -split '\r?\n') -ccontains "package:$Name"
}

function Assert-StandaloneJePlayApk([string]$Path) {
    $archive=[IO.Compression.ZipFile]::OpenRead($Path)
    try {
        foreach($name in @('identity.pk8','certificate.p7b')) {
            $asset=$archive.GetEntry("assets/offline-mfi/$name")
            if($null -eq $asset -or $asset.Length -eq 0) {
                throw 'В выбранной сборке JePlay для Jeland OS отсутствует авторизация CarPlay. Установка остановлена до подключения к ГУ.'
            }
        }
    }finally {$archive.Dispose()}
}

try {
    if(-not $Repair) {
        $manifest=Get-Content -LiteralPath (Join-Path $PSScriptRoot 'bundle.json') -Raw -Encoding UTF8 | ConvertFrom-Json
        $bundle=if($manifest.schema -eq 1){$manifest.jeplay}else{$manifest}
        $allowedBundledPackages=if($manifest.schema -eq 1){@($official,$testPackage)}else{@($official)}
        if($bundle -and ($bundle.package -cnotin $allowedBundledPackages -or $bundle.versionCode -le 0 -or $bundle.sha256 -notmatch '^[0-9a-f]{64}$' -or
            ($manifest.schema -eq 1 -and $bundle.file -notmatch '^[A-Za-z0-9_.-]+\.apk$'))) {
            throw 'Некорректное описание комплекта JePlay. Распакуйте архив заново.'
        }
        $bundledPackage=if($bundle){$bundle.package}else{$null}
        $defaultInstall=-not $ApkPath
        $usingBundledApk=$defaultInstall -and $null -ne $bundle
        if($usingBundledApk) {
            $filename=if($bundle.file){$bundle.file}else{'JePlay.apk'}
            $ApkPath=Join-Path $PSScriptRoot ('packages/'+$filename)
        }elseif($defaultInstall) {
            Write-Host 'Для этого пункта нужен полный APK JePlay.'
            if($Yes -or $VerifyOnly){throw 'APK JePlay не указан.'}
            $ApkPath=([string](Read-Host 'Укажите путь к APK или нажмите Enter, чтобы вернуться в меню')).Trim().Trim('"')
            if(-not $ApkPath){exit 2}
        }
        $apk=Read-JelandApkInfo $ApkPath
        $Package=$apk.Package
        if($Package -ceq 'ru.jeplay.app.jeland.ui') {
            throw 'Этот APK JePlay Jeland предназначен для проверки интерфейса. Для сопряжения нужен пакет ru.jeplay.app.jeland с авторизацией CarPlay.'
        }
        if($Package -cnotin @($official,$testPackage)) {
            throw 'Выбран APK другого приложения. Укажите APK JePlay.'
        }
        if($usingBundledApk -and ($Package -cne $bundle.package -or $apk.VersionCode -ne $bundle.versionCode -or $apk.Sha256 -ine $bundle.sha256)) {
            throw 'Встроенный APK JePlay не прошёл проверку. Распакуйте архив заново.'
        }
        Write-Host ("JePlay "+$apk.VersionName+" ($Package)")
        if($Package -ceq $testPackage) {
            Assert-StandaloneJePlayApk $apk.Path
        }
        if($VerifyOnly){exit 0}
    }

    $Serial=Select-JelandDevice -Root $PSScriptRoot -Serial $Serial
    if((Invoke-JePlayAdb @('shell','am','get-current-user')) -ne '0') {
        throw 'Поддерживается основной пользователь Android 0.'
    }
    $sdk=0
    $sdkText=Invoke-JePlayAdb @('shell','getprop','ro.build.version.sdk')
    if(-not [int]::TryParse($sdkText,[ref]$sdk) -or $sdk -lt 30) {
        throw 'Требуется Android 11 или новее.'
    }
    $model=Invoke-JePlayAdb @('shell','getprop','ro.product.model')
    Write-Host "$model ($Serial)"

    $variants=@(Get-InstalledJePlay)
    if(-not $Repair -and $usingBundledApk -and $Package -cin $variants) {
        $existing=Invoke-JePlayAdb @('shell','dumpsys','package',$Package)
        if($existing -match '\bversionCode=(\d+)\b' -and [long]$Matches[1] -gt $apk.VersionCode) {
            if($Package -ceq $testPackage) {
                throw 'На ГУ установлен более свежий JePlay для Jeland OS. Выберите его полный APK в пункте 6 или воспользуйтесь восстановлением прав в пункте 5.'
            }
            Write-Host 'На ГУ уже стоит более свежий JePlay. Настроим права установленной версии.'
            $Repair=$true
        }
    }
    if($Repair) {
        if($variants.Count -eq 0){throw 'JePlay не установлен. Для установки запустите START.cmd.'}
        if(-not $Package) {
            if($variants.Count -eq 1){$Package=$variants[0]}
            elseif($Yes){throw 'Установлены оба JePlay. Для восстановления с -Yes укажите -Package.'}
            else {
                Write-Host '1. Официальный JePlay'
                Write-Host '2. JePlay для Jeland OS'
                $choice=Read-Host 'Для какого приложения восстановить права?'
                if($choice -notin @('1','2')){exit 2}
                $Package=$variants[[int]$choice-1]
            }
        }
        if($Package -cnotin $variants){throw "На ГУ не установлен пакет $Package."}
        Write-Host "Восстанавливаем права $Package. Данные и версия приложения сохраняются."
        if(-not $Yes -and (Read-Host 'Продолжить? [Y/N]') -notmatch '^[YyДд]$'){exit 2}
    }else {
        if(-not $Yes -and (Read-Host 'Установить JePlay и настроить его права на выбранном устройстве? [Y/N]') -notmatch '^[YyДд]$'){exit 2}
        & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'engine/Install-APK.ps1') -ApkPath $apk.Path -Serial $Serial -Yes | Out-Host
        if($LASTEXITCODE -ne 0){exit $LASTEXITCODE}
    }

    $installed=Invoke-JePlayAdb @('shell','dumpsys','package',$Package)
    if(-not $Repair -and $installed -notmatch ('\bversionCode='+$apk.VersionCode+'\b')) {
        throw 'Не удалось подтвердить установку выбранного APK JePlay. Права не изменены.'
    }
    if($Package -cnotin @(Get-InstalledJePlay -EnabledOnly)) {
        $null=Invoke-JePlayAdb @('shell','pm','enable','--user','0',$Package)
        if($Package -cnotin @(Get-InstalledJePlay -EnabledOnly)){throw 'Android не подтвердил включение выбранного JePlay.'}
    }

    Write-Host 'Настраиваем доступ к подключению и звуку…'
    $requested=@('ACCESS_COARSE_LOCATION','ACCESS_FINE_LOCATION','RECORD_AUDIO')
    if($sdk -ge 31){$requested+=@('BLUETOOTH_CONNECT','BLUETOOTH_SCAN')}
    if($sdk -ge 33){$requested+=@('NEARBY_WIFI_DEVICES','POST_NOTIFICATIONS')}
    if($sdk -ge 37){$requested+='ACCESS_LOCAL_NETWORK'}
    $permissions=@($requested | ForEach-Object {"android.permission.$_"} | Where-Object {Test-UsesPermission $installed $_})
    foreach($permission in $permissions) {
        $null=Invoke-JePlayAdb @('shell','pm','grant','--user','0',$Package,$permission)
    }
    $granted=Invoke-JePlayAdb @('shell','dumpsys','package',$Package)
    $userBlocks=$granted -split '(?m)^[ \t]*User 0:',2
    if($userBlocks.Count -ne 2){throw "Android не вернул данные пользователя 0 для $Package."}
    $userPermissions=($userBlocks[1] -split '(?m)^[ \t]*User [1-9]\d*:',2)[0]
    foreach($permission in $permissions) {
        if($userPermissions -notmatch ('(?m)^\s*'+[regex]::Escape($permission)+':\s*granted=true\b')) {
            throw "Android не подтвердил разрешение $permission для $Package."
        }
    }
    if(Test-UsesPermission $installed 'android.permission.WRITE_SETTINGS') {
        $null=Invoke-JePlayAdb @('shell','cmd','appops','set','--user','0',$Package,'WRITE_SETTINGS','allow')
        $op=Invoke-JePlayAdb @('shell','cmd','appops','get','--user','0',$Package,'WRITE_SETTINGS')
        if($op -notmatch '(?m)^\s*WRITE_SETTINGS:\s*allow\b'){throw 'Android не подтвердил доступ JePlay к настройкам точки доступа.'}
    }
    $additionalOps=[ordered]@{
        'android.permission.REQUEST_INSTALL_PACKAGES'='REQUEST_INSTALL_PACKAGES'
        'android.permission.SYSTEM_ALERT_WINDOW'='SYSTEM_ALERT_WINDOW'
        'android.permission.PACKAGE_USAGE_STATS'='GET_USAGE_STATS'
    }
    foreach($permission in $additionalOps.Keys) {
        if(-not (Test-UsesPermission $installed $permission)){continue}
        $operation=$additionalOps[$permission]
        try {
            $null=Invoke-JePlayAdb @('shell','cmd','appops','set','--user','0',$Package,$operation,'allow')
            $state=Invoke-JePlayAdb @('shell','cmd','appops','get','--user','0',$Package,$operation)
            if($state -notmatch ('(?m)^\s*'+$operation+':\s*allow\b')){throw 'Не подтверждено.'}
        }catch {
            Write-Host "Android не подтвердил дополнительный доступ $operation. При необходимости его можно включить в настройках приложений." -ForegroundColor Yellow
        }
    }
    Write-Host "Разрешения Android проверены для $Package." -ForegroundColor Green

    $launcher=Invoke-JePlayAdb @('shell','cmd','package','resolve-activity','--brief','--user','0','-a','android.intent.action.MAIN','-c','android.intent.category.LAUNCHER','-p',$Package)
    if($launcher -notmatch ('(?m)^'+[regex]::Escape($Package)+'/[\w.$]+\s*$')) {
        throw 'Не удалось найти экран запуска JePlay. Проверьте, включено ли приложение в настройках Android.'
    }
    $component=$Matches[0].Trim()

    if($Package -ceq $official -and $testPackage -cin $variants -and $testPackage -cin @(Get-InstalledJePlay -EnabledOnly)) {
        Write-Host 'При двух активных версиях Jeland OS сначала открывает JePlay для Jeland OS.' -ForegroundColor Yellow
        if(-not $Yes -and (Read-Host 'Временно отключить JePlay для Jeland OS, сохранив его настройки? [Y/N]') -match '^[YyДд]$') {
            $null=Invoke-JePlayAdb @('shell','pm','disable-user','--user','0',$testPackage)
            if($testPackage -cin @(Get-InstalledJePlay -EnabledOnly)){throw 'Android не подтвердил отключение экспериментальной версии JePlay.'}
            Write-Host 'Включить JePlay для Jeland OS снова можно в настройках приложений Android.'
        }
    }
    if($Package -ceq $official -and (Test-EnabledPackage $oemCarPlay)) {
        Write-Host 'Штатный CarPlay включён. Он может перехватывать подключение iPhone.' -ForegroundColor Yellow
        if(-not $Yes -and (Read-Host 'Временно отключить штатный CarPlay для работы JePlay? [Y/N]') -match '^[YyДд]$') {
            try {
                $null=Invoke-JePlayAdb @('shell','pm','disable-user','--user','0',$oemCarPlay)
                if(Test-EnabledPackage $oemCarPlay){throw 'Штатный CarPlay остался включён.'}
                Write-Host 'Штатный CarPlay отключён. Включить его обратно можно в настройках приложений Android.'
            }catch {
                Write-Host 'Не удалось отключить штатный CarPlay. При сопряжении iPhone отклоните предложение запустить штатный CarPlay.' -ForegroundColor Yellow
            }
        }else {
            Write-Host 'При сопряжении iPhone отклоните предложение запустить штатный CarPlay.' -ForegroundColor Yellow
        }
    }

    # Execute the SoftAP helper only from the verified bundled APK.
    # The repair path keeps the current network configuration.
    $imported=$false
    try {
        if(-not $Repair -and $bundle -and $Package -ceq $bundledPackage -and $apk.Sha256 -ieq $bundle.sha256) {
            $import=Get-Content -LiteralPath (Join-Path $PSScriptRoot 'engine/Import-JePlaySoftAp.sh') -Raw -Encoding UTF8
            $reply=Invoke-JelandAdb -Root $PSScriptRoot -Serial $Serial -Arguments @('shell',("JEPLAY_IMPORT_PACKAGE=$Package`n"+$import)) -TimeoutSeconds 25
            $imported=$reply.Code -eq 0 -and $reply.Text -match '(?m)^JEPLAY_SOFTAP=IMPORTED\s*$'
        }
        $opened=Invoke-JePlayAdb @('shell','am','start','-W','--user','0','-n',$component)
        if($opened -notmatch '(?im)^Status:\s*ok\s*$'){throw 'Разрешения выданы, но Android не подтвердил запуск экрана JePlay.'}
        if($imported) {
            # Read only the exit status. The application's log line includes the SSID.
            $check='pid=$(pidof -s '+$Package+') && logcat -d --pid="$pid" -s SoftApImport:I | grep -q "softap import: saved "'
            $ack=Invoke-JelandAdb -Root $PSScriptRoot -Serial $Serial -Arguments @('shell',$check)
            if($ack.Code -eq 0){
                Write-Host 'JePlay подтвердил импорт параметров точки доступа.'
            }else {
                Write-Host 'JePlay не подтвердил импорт. Проверьте параметры точки доступа в настройках подключения JePlay.' -ForegroundColor Yellow
            }
        }elseif(-not $Repair) {
            Write-Host 'Параметры точки доступа можно указать в настройках подключения JePlay.' -ForegroundColor Yellow
        }
    }finally {
        if($imported) {
            $null=Invoke-JePlayAdb @('shell','rm','-f','/data/local/tmp/ru.jeplay.app-softap-import')
        }
    }
    Write-Host 'Откройте подключение iPhone на экране JePlay.' -ForegroundColor Green
    exit 0
}catch {
    Write-Host $_.Exception.Message -ForegroundColor Red
    exit 1
}
