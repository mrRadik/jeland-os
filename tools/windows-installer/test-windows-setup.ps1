#requires -version 5.1
param()
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'windows-setup.ps1') -LibraryOnly
function Check($Condition,[string]$Message){if(-not $Condition){throw $Message}}
function Reset-Fake {$script:children=@();$script:verifyCode=0;$script:actionCode=0;$script:apkPackage='ru.jeland.os'}
function Read-JelandApkInfo([string]$Path) {
    [pscustomobject]@{Package=$script:apkPackage;Path=$Path}
}
function Invoke-WindowsSetupChild([string]$Root,[string]$Script,[string[]]$Arguments) {
    $script:children+=,[pscustomobject]@{Root=$Root;Script=$Script;Arguments=$Arguments}
    if($Arguments -contains '-VerifyOnly'){return $script:verifyCode}
    return $script:actionCode
}
$cases=@(
    { $result=Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 1 -Serial DEVICE;
      Check ($result -eq 0 -and $script:children.Count -eq 2) 'OS dispatch failed';
      Check ($script:children[0].Arguments -contains '-VerifyOnly') 'Integrity not checked first';
      Check ($script:children[1].Script -eq 'install.ps1') 'Wrong OS installer';
      Check (($script:children[1].Arguments -join ' ') -eq '-Serial DEVICE') 'Device lost' },
    { $result=Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 2;
      Check ($result -eq 0 -and $script:children[1].Script -eq 'install-strelka.ps1') 'Strelka dispatch failed';
      Check ($script:children[1].Arguments.Count -eq 0) 'Unwanted device arguments' },
    { $result=Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 3 -Serial DEVICE;
      Check ($result -eq 0 -and $script:children[1].Script -eq 'configure-updates.ps1') 'Updates dispatch failed';
      Check (($script:children[1].Arguments -join ' ') -eq '-Serial DEVICE -Mode allow -Yes') 'Wrong update action' },
    { $result=Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 4 -Serial DEVICE;
      Check ($result -eq 0 -and $script:children[1].Script -eq 'install-jeplay.ps1') 'JePlay dispatch failed';
      Check (($script:children[1].Arguments -join ' ') -eq '-Serial DEVICE') 'Wrong JePlay install arguments' },
    { $result=Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 5 -Serial DEVICE;
      Check ($result -eq 0 -and $script:children[1].Script -eq 'install-jeplay.ps1') 'JePlay repair dispatch failed';
      Check (($script:children[1].Arguments -join ' ') -eq '-Serial DEVICE -Repair') 'Wrong JePlay repair arguments' },
    { $installers=@{
          'ru.jeland.os'='install.ps1'
          'com.ivolk.StrelkaGPS'='install-strelka.ps1'
          'ru.jeplay.app'='install-jeplay.ps1'
          'ru.jeplay.app.jeland'='install-jeplay.ps1'
          'ru.jeplay.app.jeland.ui'='install-jeplay.ps1'
          'another.app'='engine/Install-APK.ps1'
      }
      foreach($package in $installers.Keys){
          Reset-Fake
          $script:apkPackage=$package
          $result=Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 6 -Serial DEVICE -ApkPath '"C:\new builds\update.apk"'
          Check ($result -eq 0 -and $script:children[1].Script -eq $installers[$package]) "Wrong APK installer for $package"
          Check ($script:children[1].Arguments[3] -eq 'C:\new builds\update.apk') 'APK path with spaces was altered'
      } },
    { $script:verifyCode=1;$result=Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 2;
      Check ($result -eq 1 -and $script:children.Count -eq 1) 'Executed action after corrupt bundle' },
    { $script:actionCode=3;$result=Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 2;
      Check ($result -eq 3 -and $script:children.Count -eq 2) 'Unknown result retried or hidden' },
    { $caught=$false;try {Invoke-WindowsSetupAction -Root 'C:\kit' -Choice 'anything'}catch{$caught=$true};
      Check ($caught -and $script:children.Count -eq 0) 'Invalid menu action executed' }
)
foreach($case in $cases){Reset-Fake;& $case}
Write-Host ('PASS: '+$cases.Count+' Windows setup dispatch scenarios; no device writes')
