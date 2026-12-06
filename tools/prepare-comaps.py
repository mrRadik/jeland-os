"""Prepare the pinned CoMaps engine without installing its application.

Java/Kotlin and resources are compiled from the corresponding source submodule.
Native ARM libraries and generated map assets come from its signed public release.
Only the listed assets/libs are extracted; no upstream classes.dex/application code.
"""
import argparse
import base64
import copy
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import struct
import subprocess
import urllib.request
import zipfile
import xml.etree.ElementTree as ET

VERSION = "v2026.10.05-19"
SHA256 = "7eea2f49dd79e583e14cd9ebac3b98e754b3e351dad2522530e40cedf9b5987a"
URL = "https://codeberg.org/comaps/comaps/releases/download/" + VERSION + "/CoMaps-26100519-main-release.apk"
ROOT = Path(__file__).resolve().parent.parent


def initialize_camera_direction(abi: str, library: bytes) -> bytes:
    # Backport `bool m_preferRouteDirectionInRouting = false` in
    # df::MyPositionController. The pinned constructor leaves that byte
    # uninitialized, so free driving can use the unset route angle (north).
    # Both patches initialize it in the existing store of adjacent flags.
    # These are file offsets in the verified APKs above and below.
    patches = {
        # Widen the initial zero store. The following store sets autozoom.
        "arm64-v8a": (0x64D438, "bf820139", "bf6200b9"),
        # Zero the other bytes in the same store as the autozoom parameter.
        "x86_64": (
            0x683275,
            "c683b800000000 410fb64714 8883b9000000",
            "410fb64714 c1e008 8983b8000000 0f1f4000",
        ),
    }
    if abi not in patches:
        return library
    offset, expected_hex, replacement_hex = patches[abi]
    expected = bytes.fromhex(expected_hex)
    replacement = bytes.fromhex(replacement_hex)
    end = offset + len(expected)
    if library[offset:end] != expected or len(replacement) != len(expected):
        raise SystemExit(f"CoMaps camera patch does not match the pinned {abi} library")
    return library[:offset] + replacement + library[end:]


def extend_executable_segment(library: bytearray, start: int, code: bytes):
    # Keep every existing virtual address. Insert a page in the file at the
    # end of the executable PT_LOAD and move subsequent file offsets only.
    if library[:6] != b"\x7fELF\x02\x01":
        raise SystemExit("Expected a little-endian ELF64 CoMaps library")
    program_headers, section_headers = struct.unpack_from("<QQ", library, 32)
    program_size, program_count, section_size, section_count = struct.unpack_from("<HHHH", library, 54)
    segments = [program_headers + i * program_size for i in range(program_count)]
    loads = [(p, *struct.unpack_from("<IIQQQQQQ", library, p)) for p in segments]
    executable = next((entry for entry in loads if entry[1:3] == (1, 5)), None)
    if executable is None:
        raise SystemExit("CoMaps library has no executable segment")
    header, _, _, offset, address, _, file_size, memory_size, page_size = executable
    if (offset != 0 or address != 0 or file_size != start or memory_size != start or
            len(code) > page_size or section_headers <= start or
            any(entry[4] < start + len(code) for entry in loads if entry[1] == 1 and entry != executable)):
        raise SystemExit("Unexpected CoMaps executable segment layout")
    struct.pack_into("<QQ", library, header + 32, start + len(code), start + len(code))
    for header in segments:
        (offset,) = struct.unpack_from("<Q", library, header + 8)
        if offset >= start:
            struct.pack_into("<Q", library, header + 8, offset + page_size)
    for i in range(section_count):
        field = section_headers + i * section_size + 24
        (offset,) = struct.unpack_from("<Q", library, field)
        if offset >= start:
            struct.pack_into("<Q", library, field, offset + page_size)
    struct.pack_into("<Q", library, 40, section_headers + page_size)
    library[start:start] = code.ljust(page_size, b"\0")


def keep_imprecise_fixes_on_route(abi: str, library: bytes) -> bytes:
    # In Route::MatchLocationToRoute, let the displayed position use up to 45 m
    # of the reported horizontal uncertainty in addition to the normal route
    # tolerance. RoutingSession calls this only after checking raw GPS and
    # confirming OnRoute. Return through the original fake-segment check.
    if abi == "arm64-v8a":
        offset, stub = 0x72A110, 0xDC4320
        expected = bytes.fromhex("a11240fd 0020611e aa000054")

        def branch(source, target):
            return 0x14000000 | ((target - source) // 4 & 0x03FFFFFF)

        redirect = struct.pack("<III", branch(offset, stub), 0xD503201F, 0xD503201F)
        instructions = (
            0xFD401261,  # ldr d1, [x19, #0x20] (GPS accuracy)
            0x5C000122,  # ldr d2, stub + 40 (45 m)
            0x1E627821,  # fminnm d1, d1, d2
            0xFD4012A2,  # ldr d2, [x21, #0x20] (route tolerance)
            0x1E626821,  # fmaxnm d1, d1, d2
            0x1E612000,  # fcmp d0, d1
            0x5400004B,  # b.lt stub + 32
            branch(stub + 28, 0x72A12C),
            branch(stub + 32, offset + len(expected)),
            0xD503201F,
        )
        code = struct.pack("<10Id", *instructions, 45.0)
    elif abi == "x86_64":
        offset, stub = 0x79D31A, 0xF8E0A0
        expected = bytes.fromhex("66410f2e4620 0f830e010000")
        redirect = b"\xe9" + struct.pack("<i", stub - offset - 5) + b"\x90" * 7
        code = bytes.fromhex(
            "f20f104b20 "      # movsd xmm1, [rbx + 0x20] (GPS accuracy)
            "f20f5d0d15000000 "  # minsd xmm1, [stub + 34] (45 m)
            "f2410f5f4e20 "    # maxsd xmm1, [r14 + 0x20] (route tolerance)
            "660f2ec1 0f83"    # ucomisd xmm0, xmm1; jae failure
        )
        code += struct.pack("<i", 0x79D434 - (stub + len(code) + 4))
        code += b"\xe9" + struct.pack("<i", offset + len(expected) - (stub + len(code) + 5))
        code += struct.pack("<d", 45.0)
    else:
        return library
    if library[offset:offset + len(expected)] != expected:
        raise SystemExit(f"CoMaps route projection patch does not match the pinned {abi} library")
    patched = bytearray(library)
    patched[offset:offset + len(expected)] = redirect
    extend_executable_segment(patched, stub, code)
    return bytes(patched)


def prepare_native_library(abi: str, library: bytes) -> bytes:
    return keep_imprecise_fixes_on_route(abi, initialize_camera_direction(abi, library))


def complete_android_plurals(resources: ET.Element, qualifier: str):
    # Upstream omits some `many` categories, including fractional quantities
    # in Czech/Slovak/Lithuanian. Android Lint's locale rules require them.
    # Keep the current `other` fallback explicit in generated resources,
    # preserving both formatting and the pinned upstream checkout.
    language = qualifier.split("-")[1] if "-" in qualifier else ""
    if language not in {"iw", "he", "cs", "sk", "lt"}:
        return
    for plural in resources.findall("plurals"):
        if plural.find("item[@quantity='many']") is not None:
            continue
        other = plural.find("item[@quantity='other']")
        if other is not None:
            many = copy.deepcopy(other)
            many.set("quantity", "many")
            plural.append(many)


def prepare(output: Path):
    source = ROOT / "third_party/comaps"
    if not (source / "android/sdk/src/main/java").is_dir():
        raise SystemExit("Initialize CoMaps sources: git submodule update --init third_party/comaps")
    actual = subprocess.check_output(["git", "-C", str(source), "rev-parse", "HEAD"], text=True).strip()
    expected = "7f3b5be834f7f73abca08339b4e56dcaf1b5ec3e"
    if actual != expected:
        raise SystemExit("CoMaps sources must match " + VERSION)
    cache = ROOT / ".local/comaps/CoMaps-26100519-main-release.apk"
    cache.parent.mkdir(parents=True, exist_ok=True)
    if not cache.is_file():
        temp = cache.with_suffix(".download")
        request = urllib.request.Request(URL, headers={"User-Agent": "JelandOS-CoMaps-build/1.0"})
        with urllib.request.urlopen(request, timeout=90) as response, temp.open("wb") as target:
            while chunk := response.read(1024 * 1024):
                target.write(chunk)
        with temp.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != SHA256:
                raise SystemExit("CoMaps download checksum mismatch")
        temp.replace(cache)
    with cache.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != SHA256:
            raise SystemExit("CoMaps release checksum mismatch; remove the cache and retry")
    output.mkdir(parents=True, exist_ok=True)
    # Windows Git may check out symlinks as tiny text files. Materialize only
    # tracked SDK resources, resolving links strictly inside the upstream tree.
    entries = subprocess.check_output(["git", "-C", str(source), "ls-files", "--stage"], text=True)
    links = {line.split("\t",1)[1] for line in entries.splitlines() if line.startswith("120000 ")}
    def resource_content(path):
        for _ in range(10):
            relative = path.relative_to(source).as_posix()
            if relative not in links:
                return path.read_bytes()
            link = os.readlink(path) if path.is_symlink() else path.read_text().strip()
            path = (path.parent / link).resolve()
            if not path.is_relative_to(source):
                raise ValueError("Resource symlink escapes CoMaps sources")
        raise ValueError("Resource symlink cycle")
    for path in (source / "android/sdk/src/main/res").rglob("*"):
        if path.is_file():
            target = output / "res" / path.relative_to(source / "android/sdk/src/main/res")
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(resource_content(path))
    # Native search/POI code looks up additional labels dynamically. They live
    # in the upstream app, rather than SDK resources (e.g. hotel stars). Keep
    # those labels too; missing ones can crash upstream's debug Toast path on
    # a native worker thread. Main Jeland resources still override library names.
    ET.register_namespace("xliff", "urn:oasis:names:tc:xliff:document:1.2")
    for values in (source / "android/app/src/main/res").glob("values*"):
        if not values.is_dir():
            continue
        destination = output / "res" / values.name
        existing = set()
        for xml in destination.glob("*.xml"):
            if xml.name == "comaps-native-strings.xml":
                continue
            for entry in ET.fromstring(xml.read_bytes()):
                existing.add((entry.tag, entry.get("name")))
        supplemental = ET.Element("resources")
        for xml in values.glob("*.xml"):
            for entry in ET.fromstring(resource_content(xml)):
                key = (entry.tag, entry.get("name"))
                if entry.tag in ("string", "plurals", "string-array") and key not in existing:
                    supplemental.append(entry)
                    existing.add(key)
        if len(supplemental):
            complete_android_plurals(supplemental, values.name)
            destination.mkdir(parents=True, exist_ok=True)
            ET.ElementTree(supplemental).write(destination / "comaps-native-strings.xml", encoding="utf-8", xml_declaration=True)
    count = 0
    with zipfile.ZipFile(cache) as archive:
        for item in archive.infolist():
            name = PurePosixPath(item.filename)
            if item.is_dir() or ".." in name.parts or name.is_absolute():
                continue
            if name.parts[0] == "assets" and not str(name).startswith("assets/dexopt/"):
                destination = output.joinpath(*name.parts)
                content = archive.read(item)
            elif str(name) in ("lib/arm64-v8a/liborganicmaps.so", "lib/armeabi-v7a/liborganicmaps.so"):
                destination = output / "jniLibs" / name.parts[1] / name.name
                content = prepare_native_library(name.parts[1], archive.read(item))
            else:
                continue
            destination.parent.mkdir(parents=True, exist_ok=True)
            destination.write_bytes(content)
            count += 1
    # Use CoMaps' default textured position mesh so rotation, map projection and
    # route matching remain owned by the renderer. The texture is a crop of vehicle_top.png.
    for name in ("arrow.obj", "arrow_shadow.obj", "arrow-texture.png"):
        (output / "assets/symbols/default" / name).write_bytes((ROOT / "tools/comaps-assets" / name).read_bytes())
    countries = json.loads((output / "assets/countries.txt").read_text(encoding="utf-8"))
    # Same overview maps as the upstream full distribution. Regions remain
    # user-downloadable; the initial world/Russia overview works without a network.
    for region in countries["g"]:
        if region["id"] not in ("World", "WorldCoasts"):
            continue
        name = region["id"] + ".mwm"
        map_cache = cache.parent / str(countries["v"]) / name
        expected_digest = base64.b64decode(region["sha1_base64"])
        def valid(path):
            if not path.is_file() or path.stat().st_size != region["s"]:
                return False
            with path.open("rb") as stream:
                return hashlib.file_digest(stream, "sha1").digest() == expected_digest
        if not valid(map_cache):
            map_cache.parent.mkdir(parents=True, exist_ok=True)
            temp = map_cache.with_suffix(".download")
            for server in ("https://comaps-cdn.s3.cloud.ru", "https://cdn-fi-1.comaps.app", "https://mapgen-fi-1.comaps.app"):
                map_url = f'{server}/maps/{countries["map_series"]}/{countries["v"]}/{name}'
                try:
                    with urllib.request.urlopen(map_url, timeout=25) as response, temp.open("wb") as target:
                        while chunk := response.read(1024 * 1024):
                            target.write(chunk)
                    if valid(temp):
                        break
                except (OSError, TimeoutError) as error:
                    print(f"CoMaps overview mirror unavailable: {error}")
            if not valid(temp):
                temp.unlink(missing_ok=True)
                raise SystemExit("CoMaps overview checksum mismatch")
            temp.replace(map_cache)
        (output / "assets" / name).write_bytes(map_cache.read_bytes())
    for name in ("LICENSE", "NOTICE"):
        target = output / "assets/licenses/comaps" / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes((source / name).read_bytes())
    # The publisher's APK is ARM-only. F-Droid builds the same source tag for
    # x86_64 as well, avoiding ARM/OpenGL translation inside desktop emulators.
    x86_url = "https://f-droid.org/repo/app.comaps.fdroid_26100519.apk"
    x86_hash = "90b091be84c5a22f306729ae710b40b1cc1acf3918da6629d15da8027866dc46"
    x86_cache = cache.parent / "app.comaps.fdroid_26100519.apk"
    if not x86_cache.is_file():
        temp = x86_cache.with_suffix(".download")
        for candidate in (x86_url, x86_url.replace("/repo/", "/archive/")):
            try:
                with urllib.request.urlopen(candidate, timeout=90) as response, temp.open("wb") as target:
                    while chunk := response.read(1024 * 1024):
                        target.write(chunk)
                break
            except (OSError, TimeoutError):
                temp.unlink(missing_ok=True)
        if not temp.is_file():
            raise SystemExit("CoMaps x86_64 release unavailable from F-Droid and its archive")
        with temp.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != x86_hash:
                temp.unlink()
                raise SystemExit("CoMaps x86_64 download checksum mismatch")
        temp.replace(x86_cache)
    with x86_cache.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != x86_hash:
            raise SystemExit("CoMaps x86_64 release checksum mismatch")
    with zipfile.ZipFile(x86_cache) as archive:
        target = output / "jniLibs/x86_64/liborganicmaps.so"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(prepare_native_library("x86_64", archive.read("lib/x86_64/liborganicmaps.so")))
    provenance={"version": VERSION, "commit": actual, "sha256": SHA256, "url": URL,
                "x86_64": {"url": x86_url, "sha256": x86_hash},
                "patches": ["Initialize MyPositionController route direction preference on arm64-v8a and x86_64",
                            "Use bounded GPS uncertainty for the displayed position on an active route"]}
    (output / "provenance.json").write_text(json.dumps(provenance, indent=2) + "\n")
    (output / "assets/licenses/comaps/source.json").write_text(json.dumps(provenance, indent=2) + "\n")
    print(f"Prepared CoMaps {VERSION}: {count} engine assets/libraries")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    prepare(parser.parse_args().output.resolve())
