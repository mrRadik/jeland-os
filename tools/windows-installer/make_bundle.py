"""Package the offline Windows installer. Does not install apps or change device permissions."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import subprocess
import zipfile

ROOT=Path(__file__).resolve().parents[2]
SOURCE=Path(__file__).resolve().parent
VOICE_SHA='3da68e8a386d0e6fbc2b8964d85a02158dc2d7a7c1840c836442ad66edca5acc'

def sha(path):
    with path.open('rb') as stream:return hashlib.file_digest(stream,'sha256').hexdigest()

def identity(aapt,apk):
    import re
    data=subprocess.check_output([str(aapt),'dump','badging',str(apk)],text=True,encoding='utf-8')
    match=re.search(r"package: name='([^']+)' versionCode='([0-9]+)' versionName='([^']+)'",data)
    if not match:raise ValueError('Cannot read APK identity')
    return {'package':match[1],'versionCode':int(match[2]),'versionName':match[3]}

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk',required=True,type=Path)
    parser.add_argument('--voice',type=Path,help='Optional original RuVoice APK for noncommercial distribution')
    parser.add_argument('--jeplay',type=Path,help='Official JePlay APK (ru.jeplay.app) or standalone Jeland edition')
    parser.add_argument('--jeplay-sha256',help='SHA-256 of the approved JePlay APK')
    parser.add_argument('--aapt',required=True,type=Path)
    parser.add_argument('--adb-dir',required=True,type=Path)
    parser.add_argument('--output',required=True,type=Path)
    args=parser.parse_args()
    os_info=identity(args.aapt,args.apk)
    if os_info['package']!='ru.jeland.os':
        raise ValueError('Expected the Jeland OS APK')
    voice=None
    if args.voice:
        voice=identity(args.aapt,args.voice)
        if voice['package']!='ru.kost.ruvoice' or sha(args.voice)!=VOICE_SHA:
            raise ValueError('Expected the original RuVoice APK')
        voice['file']='ruvoice-tts-1.1.1.apk'
    if bool(args.jeplay)!=bool(args.jeplay_sha256):
        parser.error('Supply --jeplay and --jeplay-sha256 together')
    jeplay=None
    if args.jeplay:
        jeplay=identity(args.aapt,args.jeplay)
        jeplay_sha=sha(args.jeplay)
        if jeplay['package'] not in ('ru.jeplay.app','ru.jeplay.app.jeland'):
            raise ValueError('Expected a complete JePlay APK')
        if jeplay_sha!=args.jeplay_sha256.lower():
            raise ValueError('JePlay APK SHA-256 does not match the approved build')
        with zipfile.ZipFile(args.jeplay) as apk:
            if not all(name in apk.namelist() and apk.getinfo(name).file_size>0 for name in (
                'assets/offline-mfi/identity.pk8','assets/offline-mfi/certificate.p7b'
            )):
                raise ValueError('The JePlay APK lacks offline CarPlay authentication assets')
        jeplay.update(file='JePlay.apk' if jeplay['package']=='ru.jeplay.app' else 'JePlay-Jeland.apk',sha256=jeplay_sha)
    version=os_info['versionName']
    import re
    if not re.fullmatch(r'[0-9]+(?:\.[0-9]+){1,3}(?:-[A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*)?',version):raise ValueError('Unexpected version name')
    destination=args.output/f'JelandOS-Installer-{version}'
    archive=args.output/f'JelandOS-Windows-Installer-{version}.zip'
    if destination.exists() or archive.exists():raise ValueError('Choose a new output directory; an existing bundle is not overwritten')
    destination.mkdir(parents=True)
    def copy(source,name):
        target=destination/name;target.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(source,target)
    for name in ['START.cmd','RESTORE-CARPLAY.bat','install.cmd','windows-setup.ps1','install.ps1','install-strelka.cmd','install-strelka.ps1','setup-strelka.cmd','setup-strelka.ps1',
                 'install-jeplay.ps1','engine/Import-JePlaySoftAp.sh',
                 'engine/ApkMetadata.ps1','engine/StrelkaAccess.ps1','configure-updates.ps1','enable-updates.cmd','engine/InstallAssist.ps1','engine/AdbTools.ps1','engine/Install-APK.ps1',
                 'install-helper/helper.dex','install-helper/InstallVariants.java']:
        copy(SOURCE/name,name)
    for path in destination.rglob('*'):
        if path.suffix in ('.ps1','.cmd','.bat'):
            text=path.read_text('utf-8-sig').replace('\r\n','\n')
            path.write_bytes((b'\xef\xbb\xbf' if path.suffix=='.ps1' else b'')+text.replace('\n','\r\n').encode())
        elif path.suffix=='.sh':
            path.write_bytes(path.read_text('utf-8-sig').encode('utf-8'))
    os_info['file']=f'JelandOS-{version}.apk'
    copy(args.apk,'packages/'+os_info['file'])
    if voice:
        copy(args.voice,'packages/'+voice['file'])
    if jeplay:
        copy(args.jeplay,'packages/'+jeplay['file'])
    for name in ['adb.exe','AdbWinApi.dll','AdbWinUsbApi.dll']:
        copy(args.adb_dir/name,'tools/'+name)
    copy(args.adb_dir/'NOTICE.txt','licenses/ADB-NOTICE.txt')
    copy(ROOT/'LICENSE','licenses/JelandOS-LICENSE.txt')
    copy(ROOT/'THIRD_PARTY_NOTICES.md','licenses/JelandOS-THIRD-PARTY.md')
    copy(ROOT/'docs/ROAD-ALERTS.md','STRELKA.md')
    if voice:
        copy(ROOT/'app/src/main/assets/voice/ruvoice/LICENSE.txt','licenses/RuVoice-LICENSE.txt')
        copy(ROOT/'app/src/main/assets/voice/ruvoice/NOTICE.txt','licenses/RuVoice-NOTICE.txt')
    (destination/'licenses/ADB-SOURCE.txt').write_text('Android SDK Platform Tools for Windows\nhttps://dl.google.com/android/repository/platform-tools-latest-windows.zip\nhttps://android.googlesource.com/platform/packages/modules/adb/\n','utf-8')
    if jeplay:
        (destination/'licenses/JePlay-SOURCES.txt').write_text(
            f"JePlay {jeplay['versionName']} ({jeplay['package']})\n"
            "https://jeplay.ru/\n"
            "https://jeplay.ru/download/SHA256SUMS.txt\n"
            "Upstream: https://github.com/obukhow/jeplay\n"
            "https://github.com/obukhow/jeplay/blob/master/docs/THIRD_PARTY_NOTICES.md\n",
            'utf-8',
        )
    primary_apps='Jeland OS и RuVoice' if voice else 'Jeland OS'
    voice_note='RuVoice и его модель: CC BY-NC-SA 4.0, некоммерческое использование.' if voice else ''
    jeplay_note=(
        f"В архив входит JePlay {jeplay['versionName']}."
        if jeplay else
        'APK JePlay предоставляется отдельно. Укажите его путь в пункте 4.'
    )
    guide=f'''Jeland OS {version} — установщик для Windows 10/11

1. Распакуйте ZIP целиком в обычную папку. Не запускайте install.cmd из окна архива.
2. На стоянке включите ADB на ГУ: штатные настройки → Система → несколько раз
   нажать «Версия» → инженерное меню → ADB/USB2.0 → DEVICE (зависит от прошивки).
3. Подключите ГУ к компьютеру кабелем передачи данных USB. Подтвердите RSA-запрос
   на экране ГУ, если он появится. Если устройство не видно, проверьте кабель и драйвер.
4. Запустите START.cmd (или install.cmd). В меню выберите:
   1 — установить / обновить {primary_apps};
   2 — установить / обновить Стрелку и выдать права;
   3 — подключить альтернативный вариант установки обновлений;
   4 — установить / обновить JePlay и выдать права;
   5 — восстановить права уже установленного JePlay;
   6 — установить APK из файла.
   При первой установке начните с пункта 1. Для Стрелки на уже установленной
   Jeland OS выберите только пункт 2. Если устройств несколько, выберите нужное.
5. Проверьте модель/устройство и подтвердите установку буквой Y.
6. Дождитесь «Готово».
7. Если системная кнопка «Установить» не работает, согласитесь на подключение
   альтернативного варианта установки. Позже это можно сделать через enable-updates.cmd.
8. Пройдите начальную настройку Jeland OS: язык, оформление, разрешения,
   автозапуск, карты и голос.

Для приложений из ZIP интернет не нужен. Стрелка скачивается с официального
сайта: нужен интернет на компьютере. Для установки без сети положите обычную
Стрелку под именем Strelka.apk рядом с START.cmd. APK Стрелки в ZIP не включён.
Python, Android SDK и отдельный помощник не нужны.
Системный синтезатор по умолчанию не меняется. Приложения и настройки не удаляются.
Файлы комплекта проверяются до начала установки. Версии на ГУ проверяются повторно.

Разрешения Jeland OS: GPS, состояние связи, Bluetooth и уведомления (если доступны
в этой версии Android), SYSTEM_ALERT_WINDOW для автозапуска и
REQUEST_INSTALL_PACKAGES для обновлений.
Опция автозапуска включается в приложении.

Пункт 2 ставит Стрелку через тот же ADB / PackageInstaller API и выдаёт GPS,
фоновый GPS, состояние телефона, доступные Bluetooth/уведомления, работу в фоне,
окна поверх приложений, обновления APK и исключение из энергосбережения.
Доступ Jeland OS к уведомлениям подключается автоматически. Все права проверяются.
Системные экраны разрешений Android открывать не требуется. Нужна Jeland OS 125+.
При обновлении Стрелки её данные и лицензия сохраняются. Jeland OS и RuVoice
в пункте 2 не переустанавливаются. PRO и базу активируйте/загрузите в самой Стрелке.
Включите в Стрелке «Опции → Дополнительно → Вывод уведомлений», а в Jeland OS —
предупреждения Стрелки в «Настройки → Навигация → Камеры и дорожные опасности».
Как скрыть большие окна — STRELKA.md.
Условия использования Стрелки определяет её разработчик: https://www.ivolk.ru/

Пункт 4 устанавливает или обновляет JePlay. {jeplay_note}
Для сопряжения нужен полный APK с авторизацией CarPlay.
Пункт 5 восстанавливает права выбранного установленного JePlay без переустановки.
После выдачи прав Android проверяет их состояние и открывает JePlay.
Для беспроводного CarPlay нужна локальная связь iPhone с точкой доступа ГУ.
Если JePlay не получил параметры точки доступа, укажите их в настройках подключения.
В официальном JePlay 0.2.21.100 и новее включите «Делиться с другими лаунчерами»
и выключите «Карта CarPlay на приборной панели». Подключите iPhone и откройте
«Навигация → CarPlay» в Jeland OS.
Jeland OS передаёт в JePlay 0.2.21.106 и новее параметры карты при открытии CarPlay.
Если iPhone был подключён при первом открытии карты, переподключите его один раз.
По умолчанию выбран поток 960 × 1280, масштаб 100%, курсор 60% по горизонтали
и 45% по вертикали. Установщик сохраняет текущее состояние штатного CarPlay.
Чтобы снова включить штатный CarPlay, запустите RESTORE-CARPLAY.bat.
Выбранный источник карты используется также виджетом главного экрана и нашей
приборной панелью в режиме карты. В «Настройки → Навигация → Карта CarPlay»
под кнопкой «Расширенные настройки» можно изменить параметры карты.
Если установлена прежняя экспериментальная версия JePlay для Jeland OS,
согласитесь на её временное отключение в пункте 4, чтобы Jeland OS использовала
официальный JePlay. Данные и настройки прежней версии сохраняются.

Чтобы установить новый APK, укажите его путь в пункте 6 или перетащите файл
на START.cmd. Для Jeland OS, Стрелки и JePlay меню выбирает их штатную настройку прав
по пакету Android. Выбранный APK Jeland OS обновляется отдельно от RuVoice.
Для остальных APK выполняется обычная установка через ADB.

Альтернативная установка подключается только после отдельного согласия. Служба
Jeland OS нажимает «Установить» только для начатого и подтверждённого вами обновления
Jeland OS. Доступ сохраняется после перезагрузки; другие службы не изменяются.
Отключение: enable-updates.cmd запускает настройки этой функции с компьютера;
configure-updates.ps1 -Mode revoke отключает только службу Jeland OS.

Если установка не подтверждена, следующие действия автоматически не выполняются.
Не запускайте повтор вслепую при неизвестном результате: проверьте версии на ГУ.
Сообщения и результаты сохраняются рядом с установщиком в папке logs.
Сначала устраните проблему, затем повторите установку.

{voice_note}
Авторы, исходники и тексты лицензий компонентов находятся в папке licenses.
Поддерживаемая модель — Jeland J7 / Desay, Android 11+. Другие ГУ требуют адаптации.
https://github.com/mrRadik/jeland-os
'''
    (destination/'INSTALL.txt').write_bytes(b'\xef\xbb\xbf'+guide.replace('\n','\r\n').encode())
    files=[]
    for path in sorted(destination.rglob('*')):
        if path.is_file():files.append({'path':path.relative_to(destination).as_posix(),'bytes':path.stat().st_size,'sha256':sha(path)})
    manifest={'schema':1,'os':os_info,'voice':voice,'jeplay':jeplay,'files':files}
    (destination/'bundle.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n','utf-8')
    sums=''.join(f'{item["sha256"]}  {item["path"]}\n' for item in files)
    sums+=sha(destination/'bundle.json')+'  bundle.json\n'
    (destination/'SHA256SUMS.txt').write_text(sums,'utf-8')
    with zipfile.ZipFile(archive,'x',zipfile.ZIP_DEFLATED,compresslevel=6) as output:
        for path in sorted(destination.rglob('*')):
            if path.is_file():output.write(path,destination.name+'/'+path.relative_to(destination).as_posix())
    with zipfile.ZipFile(archive) as output:
        if output.testzip() is not None:raise ValueError('ZIP failed integrity check')
    print(json.dumps({'zip':str(archive),'bytes':archive.stat().st_size,'sha256':sha(archive),
        'os':os_info,'voice':voice,'jeplay':jeplay},ensure_ascii=False),flush=True)

if __name__=='__main__':main()
