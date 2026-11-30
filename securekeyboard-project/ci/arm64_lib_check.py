#!/usr/bin/env python3
"""Check the arm64 speech library inside an APK.

usage: arm64_lib_check.py <apk> shipped|baseline

shipped:  the library is AArch64 and carries dot-product instructions (armv8.2-a+dotprod+fp16),
          as built for phones. The emulator's arm64 translator cannot run these, so the shipped
          library is checked here, statically, and the translated run uses the baseline build.
baseline: the CI-only test build (SK_ARM64_BASELINE=1) has no dot-product instructions, so a run
          under translation exercises the arm64 code path rather than crashing on SIGILL.
"""
from __future__ import annotations

import struct
import sys
import zipfile

LIB = "lib/arm64-v8a/libsecurekeyboard_whisper.so"
EM_AARCH64 = 183
# SDOT/UDOT, vector and by-element forms.
DOT_FORMS = ((0xBF20FC00, 0x0E809400), (0xBF20FC00, 0x2E809400), (0xBFC0F400, 0x0F80E000), (0xBFC0F400, 0x2F80E000))


def text_section(elf: bytes) -> bytes:
    shoff = struct.unpack_from("<Q", elf, 0x28)[0]
    shentsize, shnum, shstrndx = struct.unpack_from("<HHH", elf, 0x3A)
    def section(i: int) -> tuple[int, int, int]:
        base = shoff + i * shentsize
        name, = struct.unpack_from("<I", elf, base)
        offset, size = struct.unpack_from("<QQ", elf, base + 0x18)
        return name, offset, size
    _, str_off, _ = section(shstrndx)
    for i in range(shnum):
        name, offset, size = section(i)
        end = elf.index(b"\0", str_off + name)
        if elf[str_off + name:end] == b".text":
            return elf[offset:offset + size]
    raise SystemExit("ARM64_LIB_FAIL no .text section")


def main() -> int:
    apk, kind = sys.argv[1], sys.argv[2]
    with zipfile.ZipFile(apk) as z:
        abis = sorted({n.split("/")[1] for n in z.namelist() if n.startswith("lib/")})
        if LIB not in z.namelist():
            print(f"ARM64_LIB_FAIL {LIB} missing; ABIs in APK: {abis}")
            return 1
        elf = z.read(LIB)
    if elf[:4] != b"\x7fELF" or struct.unpack_from("<H", elf, 0x12)[0] != EM_AARCH64:
        print("ARM64_LIB_FAIL the arm64 library is not an AArch64 ELF")
        return 1
    text = text_section(elf)
    dots = 0
    for i in range(0, len(text) - 3, 4):
        word, = struct.unpack_from("<I", text, i)
        if any(word & mask == value for mask, value in DOT_FORMS):
            dots += 1
    print(f"ARM64_LIB {kind} abis={abis} text_bytes={len(text)} sdot_udot={dots}")
    if kind == "shipped" and dots == 0:
        print("ARM64_LIB_FAIL the shipped library has no dot-product code; the phone build lost its fast kernels")
        return 1
    if kind == "baseline" and dots != 0:
        print("ARM64_LIB_FAIL the baseline test library still has dot-product code; the translator cannot run it")
        return 1
    print(f"ARM64_LIB_OK {kind}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
