#!/usr/bin/env python3
"""Package a verified JePlay APK for offline installation from Windows."""

import argparse
import json
from pathlib import Path
import zipfile

from make_bundle import ROOT, SOURCE, identity, sha


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--apk-sha256", required=True, help="SHA-256 from the official JePlay checksum list")
    parser.add_argument("--aapt", required=True, type=Path)
    parser.add_argument("--adb-dir", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()

    checksum = sha(args.apk)
    if checksum != args.apk_sha256.lower():
        parser.error("JePlay APK does not match the official checksum")
    bundle = identity(args.aapt, args.apk)
    version = bundle["versionName"]
    if bundle["package"] != "ru.jeplay.app":
        parser.error("Expected an official JePlay APK")
    bundle["sha256"] = checksum
    folder = "JePlay-Offline-Windows"
    files = {
        "START.cmd": SOURCE / "install-jeplay.cmd",
        "REPAIR.cmd": SOURCE / "repair-jeplay.cmd",
        "install-jeplay.ps1": SOURCE / "install-jeplay.ps1",
        "engine/AdbTools.ps1": SOURCE / "engine/AdbTools.ps1",
        "engine/ApkMetadata.ps1": SOURCE / "engine/ApkMetadata.ps1",
        "engine/Install-APK.ps1": SOURCE / "engine/Install-APK.ps1",
        "engine/Import-JePlaySoftAp.sh": SOURCE / "engine/Import-JePlaySoftAp.sh",
        "install-helper/helper.dex": SOURCE / "install-helper/helper.dex",
        "install-helper/InstallVariants.java": SOURCE / "install-helper/InstallVariants.java",
        "packages/JePlay.apk": args.apk,
        "licenses/JelandOS-LICENSE.txt": ROOT / "LICENSE",
        "licenses/ADB-NOTICE.txt": args.adb_dir / "NOTICE.txt",
        "tools/adb.exe": args.adb_dir / "adb.exe",
        "tools/AdbWinApi.dll": args.adb_dir / "AdbWinApi.dll",
        "tools/AdbWinUsbApi.dll": args.adb_dir / "AdbWinUsbApi.dll",
    }
    for path in files.values():
        if not path.is_file():
            parser.error(f"Missing input: {path}")

    guide = f"""Офлайн-установка JePlay с Windows 10/11

В комплект входит официальный JePlay {version} с авторизацией CarPlay.
Интернет, браузер, Python и Android SDK для установки не требуются.

1. Распакуйте весь архив в папку на ноутбуке.
2. На стоянке включите USB-отладку в инженерном меню Jeland J7.
   Чтобы открыть меню, в штатных настройках «Система» нажмите «Версия» 10 раз.
   Выберите ADB или USB2.0 → DEVICE в зависимости от прошивки.
   Подключите ноутбук к магнитоле кабелем передачи данных USB и подтвердите
   RSA-запрос на экране магнитолы, если он появится.
3. Запустите START.cmd для установки комплектного APK. Если ADB видит несколько
   устройств, выберите магнитолу. Проверьте её имя и подтвердите действие буквой Y.
   Чтобы установить другой APK JePlay, перетащите файл на START.cmd.
   Если JePlay уже установлен и нужны только права, запустите REPAIR.cmd.
   Если видны две сборки, выберите нужную. REPAIR.cmd сохраняет APK и данные.
4. Когда откроется JePlay, подключите iPhone. Для беспроводного CarPlay нужна
   локальная связь Wi-Fi с магнитолой. Интернет с ноутбука раздавать не нужно.

Установщик читает пакет и версию выбранного APK из манифеста. Android обновляет
приложение с тем же пакетом и подписью, сохраняя данные. Если на ГУ уже стоит
официальная версия новее комплектной, START.cmd настраивает права этой версии.
Права выдаются только выбранной версии и проверяются на ГУ.

Облегчённый тестовый APK JePlay для Jeland OS поставлялся без файлов авторизации.
Если нужен рабочий CarPlay, начните с комплектного официального APK. Если
установлены обе версии, установщик предложит временно отключить тестовый JePlay,
чтобы в Jeland OS открывался официальный. Настройки и данные сохраняются.

Если ГУ не передало параметры точки доступа, укажите их в настройках подключения
JePlay. Разрешения Android и авторизация CarPlay проверяются отдельно.

В JePlay 0.2.21.100 и новее включите передачу карты сторонним лаунчерам;
карту на приборной панели можно выключить. В более ранних версиях источник
карты для Jeland OS зависит от настройки карты на приборной панели.
Экран «Навигация → CarPlay» появляется в версиях Jeland OS с поддержкой JePlay.

Официальная инструкция: https://jeplay.ru/install.html
Поддержка встраивания: https://github.com/obukhow/jeplay/blob/master/docs/LAUNCHER_INTEGRATION.md
"""
    sources = (
        f"APK: https://jeplay.ru/download/JePlay-{version}.apk\n"
        "SHA-256: https://jeplay.ru/download/SHA256SUMS.txt\n"
        "Исходники JePlay: https://github.com/obukhow/jeplay\n"
        "Лицензии JePlay: https://github.com/obukhow/jeplay/blob/master/docs/THIRD_PARTY_NOTICES.md\n"
        "Android Platform Tools: https://developer.android.com/tools/releases/platform-tools\n"
        "Исходники ADB: https://android.googlesource.com/platform/packages/modules/adb/\n"
    )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.output, "x", zipfile.ZIP_DEFLATED) as archive:
        for name, path in files.items():
            if path.suffix in (".ps1", ".cmd", ".sh"):
                text = path.read_text("utf-8-sig")
                if path.suffix != ".sh":
                    text = text.replace("\n", "\r\n")
                encoding = "utf-8-sig" if path.suffix == ".ps1" else "utf-8"
                archive.writestr(f"{folder}/{name}", text.encode(encoding))
            else:
                archive.write(path, f"{folder}/{name}")
        archive.writestr(f"{folder}/INSTALL.txt", guide.encode("utf-8-sig"))
        archive.writestr(f"{folder}/bundle.json", json.dumps(bundle) + "\n")
        archive.writestr(f"{folder}/licenses/SOURCES.txt", sources.encode("utf-8-sig"))

    with zipfile.ZipFile(args.output) as archive:
        damaged = archive.testzip()
        if damaged is not None:
            raise OSError(f"Invalid ZIP entry: {damaged}")
    print(args.output)


if __name__ == "__main__":
    main()
