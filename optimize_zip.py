# -*- coding: utf-8 -*-
"""Repack an APK with better deflate compression and 4K/4-byte alignment.

Usage: python optimize_zip.py <input.apk> <output.apk>
"""
import struct
import sys
import zipfile
import zlib

ALIGN_EXTRA_ID = 0xD935  # Android APK alignment extra field (2-byte len + 2-byte align)


def optimize(src, dst):
    zf = zipfile.ZipFile(src)
    infos = zf.infolist()
    out = open(dst, "wb")
    central = []
    offset = 0
    saved = 0
    for info in infos:
        name = info.filename
        data = zf.read(name)
        is_dir = name.endswith("/")
        orig_csize = info.compress_size
        if is_dir:
            comp_type = zipfile.ZIP_STORED
            payload = b""
        else:
            if name == "resources.arsc":
                comp_type = zipfile.ZIP_STORED
                payload = data
            else:
                co = zlib.compressobj(9, zlib.DEFLATED, -15)
                comp = co.compress(data) + co.flush()
                if len(comp) < len(data):
                    comp_type = zipfile.ZIP_DEFLATED
                    payload = comp
                else:
                    comp_type = zipfile.ZIP_STORED
                    payload = data
        crc = zlib.crc32(data) & 0xFFFFFFFF
        extra = b""
        if comp_type == zipfile.ZIP_STORED:
            align = 4096 if name.endswith(".so") else 4
            base = offset + 30 + len(name.encode("utf-8"))
            pad = (-(base)) % align
            if pad:
                if pad >= 6:
                    extra = struct.pack("<HHH", ALIGN_EXTRA_ID, pad - 4, align) + b"\x00" * (pad - 6)
                else:
                    extra = b"\x00" * pad
        flags = 0x800 if any(ord(c) > 127 for c in name) else 0
        nb = name.encode("utf-8")
        local = struct.pack(
            "<IHHHHHIIIHH",
            0x04034B50,
            20,
            flags,
            comp_type,
            0,
            0x21,
            crc,
            len(payload),
            len(data),
            len(nb),
            len(extra),
        ) + nb + extra
        out.write(local)
        data_off = offset + len(local)
        out.write(payload)
        central.append((nb, flags, comp_type, crc, len(payload), len(data), offset))
        offset = data_off + len(payload)
        if orig_csize > len(payload):
            saved += orig_csize - len(payload)
    cd_start = offset
    for nb, flags, comp_type, crc, csize, usize, off in central:
        out.write(
            struct.pack(
                "<IHHHHHHIIIHHHHHII",
                0x02014B50,
                20,
                20,
                flags,
                comp_type,
                0,
                0x21,
                crc,
                csize,
                usize,
                len(nb),
                0,
                0,
                0,
                0,
                0,
                off,
            )
            + nb
        )
    cd_size = out.tell() - cd_start
    out.write(struct.pack("<IHHHHIIH", 0x06054B50, 0, 0, len(central), len(central), cd_size, cd_start, 0))
    out.close()
    print("optimize done, saved vs source compressed:", round(saved / 1048576, 2), "MB")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("Usage: python optimize_zip.py <input.apk> <output.apk>")
    optimize(sys.argv[1], sys.argv[2])