"""Build an offline macOS installer from the matching Windows release bundle and Google Platform-Tools."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


SOURCE = Path(__file__).resolve().parent
ROOT = SOURCE.parents[1]
HELPER = ROOT / 'tools/windows-installer/install-helper'
VERSION = re.compile(r'[0-9]+(?:\.[0-9]+){1,3}(?:[.-][A-Za-z0-9]+)*')
VOICE_SHA256 = '3da68e8a386d0e6fbc2b8964d85a02158dc2d7a7c1840c836442ad66edca5acc'


def sha256(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def read_release(bundle):
    manifest = json.loads((bundle / 'bundle.json').read_text(encoding='utf-8-sig'))
    os_info = manifest['os']
    voice = manifest['voice']
    version = os_info['versionName']
    if (
        manifest['schema'] != 1 or os_info['package'] != 'ru.jeland.os' or
        voice['package'] != 'ru.kost.ruvoice' or voice['versionName'] != '1.1.1' or
        not VERSION.fullmatch(version) or os_info['file'] != f'JelandOS-{version}.apk' or
        voice['file'] != 'ruvoice-tts-1.1.1.apk' or
        any(type(item['versionCode']) is not int or item['versionCode'] <= 0 for item in (os_info, voice))
    ):
        raise ValueError('Unexpected Windows release metadata')

    for package in (os_info, voice):
        path = 'packages/' + package['file']
        entries = [item for item in manifest['files'] if item['path'] == path]
        apk = bundle / path
        if len(entries) != 1 or apk.stat().st_size != entries[0]['bytes'] or sha256(apk) != entries[0]['sha256']:
            raise ValueError(f'APK checksum or size did not match the Windows release manifest: {path}')
    if sha256(bundle / 'packages' / voice['file']) != VOICE_SHA256:
        raise ValueError('Non-original RuVoice APK')
    return os_info, voice


def archive_bundle(folder, destination):
    with ZipFile(destination, 'x', ZIP_DEFLATED, compresslevel=6) as archive:
        for path in sorted(folder.rglob('*')):
            if not path.is_file():
                continue
            relative = path.relative_to(folder).as_posix()
            entry = ZipInfo.from_file(path, f'{folder.name}/{relative}')
            entry.create_system = 3
            mode = 0o755 if relative in ('START.command', 'tools/adb') else 0o644
            entry.external_attr = (stat.S_IFREG | mode) << 16
            entry.compress_type = ZIP_DEFLATED
            with path.open('rb') as source, archive.open(entry, 'w') as archive_file:
                shutil.copyfileobj(source, archive_file, length=1024 * 1024)
    with ZipFile(destination) as archive:
        if archive.testzip() is not None:
            raise ValueError('ZIP failed integrity check')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--windows-bundle', required=True, type=Path, help='Extracted Windows bundle directory with bundle.json and packages/')
    parser.add_argument('--platform-tools', required=True, type=Path, help='Google platform-tools-latest-darwin.zip')
    parser.add_argument('--output', required=True, type=Path, help='Destination ZIP path')
    args = parser.parse_args()
    if args.output.exists():
        parser.error('Choose a new output path')

    os_info, voice = read_release(args.windows_bundle)
    version = os_info['versionName']
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.output.parent, prefix='macos-build-') as staging_path:
        staging = Path(staging_path)
        folder = staging / f'JelandOS-macOS-Installer-{version}'
        for directory in ('packages', 'install-helper', 'tools', 'licenses'):
            (folder / directory).mkdir(parents=True)

        (folder / 'START.command').write_text((SOURCE / 'START.command').read_text(encoding='utf-8'), encoding='utf-8', newline='\n')
        shutil.copyfile(SOURCE / 'INSTALL.txt', folder / 'INSTALL.txt')
        shutil.copyfile(ROOT / 'docs/ROAD-ALERTS.md', folder / 'STRELKA.md')
        for name in ('helper.dex', 'InstallVariants.java'):
            shutil.copyfile(HELPER / name, folder / 'install-helper' / name)
        for package in (os_info, voice):
            apk = Path('packages') / package['file']
            shutil.copyfile(args.windows_bundle / apk, folder / apk)
        (folder / 'packages/versions.txt').write_text(
            f'{version} {os_info["versionCode"]} {voice["versionCode"]}\n', encoding='ascii', newline='\n')

        with ZipFile(args.platform_tools) as google:
            adb = google.read('platform-tools/adb')
            if adb[:4] not in (b'\xca\xfe\xba\xbe', b'\xca\xfe\xba\xbf'):
                raise ValueError('Expected the universal macOS adb from Google Platform-Tools')
            (folder / 'tools/adb').write_bytes(adb)
            (folder / 'tools/adb-version.txt').write_bytes(google.read('platform-tools/source.properties'))
            (folder / 'licenses/ADB-NOTICE.txt').write_bytes(google.read('platform-tools/NOTICE.txt'))
        (folder / 'licenses/ADB-SOURCE.txt').write_text(
            'Android SDK Platform-Tools for macOS\n'
            'https://dl.google.com/android/repository/platform-tools-latest-darwin.zip\n'
            'https://android.googlesource.com/platform/packages/modules/adb/\n', encoding='utf-8')
        shutil.copyfile(ROOT / 'LICENSE', folder / 'licenses/JelandOS-LICENSE.txt')
        shutil.copyfile(ROOT / 'THIRD_PARTY_NOTICES.md', folder / 'licenses/JelandOS-THIRD-PARTY.md')
        voice_assets = ROOT / 'app/src/main/assets/voice/ruvoice'
        for name in ('LICENSE.txt', 'NOTICE.txt'):
            shutil.copyfile(voice_assets / name, folder / 'licenses' / f'RuVoice-{name}')

        checksums = ''.join(f'{sha256(path)}  {path.relative_to(folder).as_posix()}\n'
                            for path in sorted(folder.rglob('*')) if path.is_file())
        (folder / 'SHA256SUMS.txt').write_text(checksums, encoding='ascii', newline='\n')
        temporary_zip = staging / 'bundle.zip'
        archive_bundle(folder, temporary_zip)
        os.link(temporary_zip, args.output)
    print(json.dumps({'zip': str(args.output), 'bytes': args.output.stat().st_size, 'sha256': sha256(args.output)}))


if __name__ == '__main__':
    main()
