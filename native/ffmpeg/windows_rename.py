#!/usr/bin/env python3
"""Give the embedded Windows FFmpeg DLLs process-unique base names.

Windows resolves a DLL's imports by *base name* against the modules already loaded
in the process. Another mod that bundles stock bytedeco FFmpeg (thefool_video does)
loads ``avutil-60.dll``/``avcodec-62.dll``/... first, and our JNI bindings then bind
to that older copy, which lacks the newer exports. Renaming our copies makes the
imports resolve only to our own files.

Replacement names keep the exact byte length of the original so the PE import
tables can be rewritten in place without rebuilding sections. This module is used
by recipe.package_platform and can be run directly on a directory of stock DLLs:

    python -B native/ffmpeg/windows_rename.py <directory-with-dlls> [--verify]

With ``--verify`` it only inspects the directory and fails when any stock base
name is still imported.
"""

from __future__ import annotations

import argparse
import struct
import sys
from pathlib import Path

# stock name -> unique name, byte-for-byte same length (required for in-place patching)
RENAMES = {
    "avutil-60.dll": "muoavutil.dll",
    "swresample-6.dll": "muoresampler.dll",
    "avcodec-62.dll": "muocodec62.dll",
    "avformat-62.dll": "muoformat62.dll",
    "swscale-9.dll": "muoscale9.dll",
}

# Dependency order used when the runtime preloads the cohort; keep in sync with
# FfmpegRuntimeImpl.WINDOWS_PRELOAD.
PRELOAD_ORDER = ("muoavutil.dll", "muoresampler.dll", "muocodec62.dll", "muoformat62.dll", "muoscale9.dll")


class PeFormatError(ValueError):
    pass


def _u16(data: bytes, offset: int) -> int:
    return struct.unpack_from("<H", data, offset)[0]


def _u32(data: bytes, offset: int) -> int:
    return struct.unpack_from("<I", data, offset)[0]


def _sections(data: bytes):
    if data[:2] != b"MZ":
        raise PeFormatError("missing DOS header")
    pe = _u32(data, 0x3C)
    if data[pe:pe + 4] != b"PE\0\0":
        raise PeFormatError("missing PE signature")
    coff = pe + 4
    count = _u16(data, coff + 2)
    optional_size = _u16(data, coff + 16)
    optional = coff + 20
    magic = _u16(data, optional)
    if magic not in (0x10B, 0x20B):
        raise PeFormatError("unknown optional header magic 0x%x" % magic)
    directory = optional + (112 if magic == 0x20B else 96)
    headers = optional + optional_size
    sections = []
    for index in range(count):
        entry = headers + index * 40
        virtual_size = _u32(data, entry + 8)
        virtual_address = _u32(data, entry + 12)
        raw_size = _u32(data, entry + 16)
        raw_pointer = _u32(data, entry + 20)
        sections.append((virtual_address, max(virtual_size, raw_size), raw_pointer, raw_size))
    return sections, directory


def _offset(data: bytes, sections, rva: int) -> int:
    for virtual_address, span, raw_pointer, raw_size in sections:
        if virtual_address <= rva < virtual_address + span:
            delta = rva - virtual_address
            if delta >= raw_size:
                raise PeFormatError("RVA 0x%x is not backed by file data" % rva)
            return raw_pointer + delta
    raise PeFormatError("RVA 0x%x is outside every section" % rva)


def _cstring(data: bytes, offset: int) -> bytes:
    end = data.index(b"\0", offset)
    return data[offset:end]


def import_name_slots(data: bytes) -> list[tuple[int, bytes]]:
    """Return (file_offset, name_bytes) for every imported DLL name, including delay imports."""
    sections, directory = _sections(data)
    slots = []
    for entry_index, stride in ((1, 20), (13, 32)):
        rva = _u32(data, directory + entry_index * 8)
        if not rva:
            continue
        offset = _offset(data, sections, rva)
        while True:
            name_rva = _u32(data, offset + (12 if stride == 20 else 4))
            if name_rva == 0:
                break
            name_offset = _offset(data, sections, name_rva)
            slots.append((name_offset, _cstring(data, name_offset)))
            offset += stride
    return slots


def patch_imports(path: Path, renames: dict[str, str] = RENAMES) -> int:
    """Rewrite imported DLL names in place. Returns the number of rewritten slots."""
    data = bytearray(path.read_bytes())
    changed = 0
    for offset, name in import_name_slots(bytes(data)):
        text = name.decode("ascii", "strict")
        replacement = renames.get(text)
        if replacement is None:
            continue
        encoded = replacement.encode("ascii")
        if len(encoded) != len(name):
            raise PeFormatError("replacement %r is not the same length as %r" % (replacement, text))
        data[offset:offset + len(encoded)] = encoded
        changed += 1
    if changed:
        path.write_bytes(bytes(data))
    return changed


def stock_imports(path: Path, renames: dict[str, str] = RENAMES) -> list[str]:
    names = [name.decode("ascii", "strict") for _, name in import_name_slots(path.read_bytes())]
    return [name for name in names if name in renames]


def rename_cohort(directory: Path, *, patch_imports_first: bool = True) -> tuple[list[str], list[str]]:
    """Patch import tables, then rename the five core DLLs. Idempotent for already renamed input.

    ``patch_imports_first=False`` is for synthetic fixtures that only check naming and
    layout; it never reads PE headers.
    """
    directory = Path(directory)
    patched = []
    if patch_imports_first:
        for path in sorted(directory.glob("*.dll")):
            count = patch_imports(path)
            if count:
                patched.append("%s:%d" % (path.name, count))
    renamed = []
    for old, new in RENAMES.items():
        source, target = directory / old, directory / new
        if source.is_file():
            if target.exists():
                raise PeFormatError("both %s and %s exist" % (old, new))
            source.rename(target)
            renamed.append("%s->%s" % (old, new))
    return patched, renamed


def verify_cohort(directory: Path, *, inspect_imports: bool = True) -> None:
    directory = Path(directory)
    problems = []
    for name in PRELOAD_ORDER:
        if not (directory / name).is_file():
            problems.append("missing renamed library " + name)
    for path in sorted(directory.glob("*.dll")):
        if inspect_imports:
            stale = stock_imports(path)
            if stale:
                problems.append("%s still imports %s" % (path.name, ", ".join(stale)))
        if path.name in RENAMES:
            problems.append("stock-named library still present: " + path.name)
    if problems:
        raise PeFormatError("; ".join(problems))


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--verify", action="store_true")
    args = parser.parse_args(argv)
    if args.verify:
        verify_cohort(args.directory)
        print("verified: unique base names, no stock imports")
        return 0
    patched, renamed = rename_cohort(args.directory)
    for line in patched:
        print("patched imports", line)
    for line in renamed:
        print("renamed", line)
    verify_cohort(args.directory)
    return 0


if __name__ == "__main__":
    sys.exit(main())
