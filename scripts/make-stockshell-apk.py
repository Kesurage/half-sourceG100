#!/usr/bin/env python3
"""v0.7.5 stockshell build: repackage the pinned nillerusr engine APK under
our package/signature.

The stock app (com.valvesoftware.source, me.nillerusr.LauncherActivity) is a
complete, field-proven standalone launcher that reads the SAME
/sdcard/srceng layout we already populate. Instead of maintaining our own
forked SDLActivity/EngineHost shell (the suspected first-present killer),
v0.7.5 ships the stock Java shell verbatim:

  - AndroidManifest.xml: string pool rebuild (package -> com.z.halfsourceg100,
    versionName -> 0.7.5) + versionCode attr -> 19. Everything else untouched.
  - classes.dex, res/, resources.arsc, assets/, lib/arm64-v8a/: byte-identical.
  - lib/armeabi-v7a/: dropped (64-bit only, halves the size).
  - re-signed with keystore/halfsource.keystore so it installs over v0.5-0.7.4.
"""
import struct, sys, zipfile, subprocess, os

STOCK = sys.argv[1] if len(sys.argv) > 1 else \
    '/home/z/my-project/half-sourceG100/engine-pack/srceng-engine-v1.17.0025.apk'
OUT_RAW = '/tmp/stockshell-unsigned.apk'
OUT_ALIGNED = '/tmp/stockshell-aligned.apk'
OUT_SIGNED = sys.argv[2] if len(sys.argv) > 2 else \
    '/home/z/my-project/download/HalfSourceG100-Engine-0.7.5-stockshell.apk'
BT = '/tmp/my-project/android-build/build-tools/34.0.0'
KEY = '/home/z/my-project/half-sourceG100/keystore/halfsource.keystore'

NEW_PKG = 'com.z.halfsourceg100'
NEW_VER = '0.7.5'
NEW_CODE = 19

# ---------------- AXML string pool rebuild ----------------

def parse_pool(data):
    """Return (strings, is_utf8, flags) from the first string-pool chunk."""
    assert data[:4] == b'\x03\x00\x08\x00', 'not AXML'
    o = 8
    while o < len(data):
        ctype, hsize, csize = struct.unpack_from('<HHI', data, o)
        if ctype == 0x0001:
            nstr, flags = struct.unpack_from('<II', data, o + 8)
            str_start = struct.unpack_from('<I', data, o + 20)[0]
            is_utf8 = bool(flags & (1 << 8))
            offs = [struct.unpack_from('<I', data, o + 28 + 4 * i)[0]
                    for i in range(nstr)]
            strings = []
            for so in offs:
                p = o + str_start + so
                if is_utf8:
                    def declen(pp):
                        l = data[pp]; pp += 1
                        if l & 0x80:
                            l = ((l & 0x7f) << 8) | data[pp]; pp += 1
                        return l, pp
                    _, p = declen(p)          # char count (unused)
                    bl, p = declen(p)         # byte count
                    strings.append(data[p:p + bl].decode('utf-8', 'replace'))
                else:
                    l = struct.unpack_from('<H', data, p)[0]; p += 2
                    if l & 0x8000:
                        l = ((l & 0x7fff) << 16) | struct.unpack_from('<H', data, p)[0]
                        p += 2
                    strings.append(data[p:p + 2 * l].decode('utf-16-le', 'replace'))
            return strings, is_utf8, flags
        o += csize if csize else hsize
    raise SystemExit('no string pool found')

def encode_len(n, two_byte_marker):
    if n < 128:
        return bytes([n])
    return bytes([(two_byte_marker | (n >> 8)) & 0xff, n & 0xff])

def build_pool(strings, is_utf8, flags=0):
    """Serialize a string pool chunk (no styles)."""
    nstr = len(strings)
    offs, blob = [], b''
    for s in strings:
        offs.append(len(blob))
        if is_utf8:
            b = s.encode('utf-8')
            blob += encode_len(len(s), 0x80) + encode_len(len(b), 0x80) + b + b'\x00'
        else:
            u = s.encode('utf-16-le')
            blob += _len16(len(s)) + u + b'\x00\x00'
    # header: type, headerSize(28), size, stringCount, styleCount(0),
    # flags, stringsStart, stylesStart(0)
    header_size = 28
    strings_start = header_size + 4 * nstr
    pool_size = strings_start + len(blob)
    pad = (pool_size + 3) & ~3
    blob += b'\x00' * (pad - pool_size)
    pool_size = pad
    flags = (1 << 8) if is_utf8 else (1 << 16)  # UTF8_FLAG / not needed but keep sorted flag off
    hdr = struct.pack('<HHIIIIII', 0x0001, header_size, pool_size, nstr,
                      0, flags, strings_start, 0)
    return hdr + b''.join(struct.pack('<I', o) for o in offs) + blob

def _len16(n):
    if n < 0x8000:
        return struct.pack('<H', n)
    return struct.pack('<HH', 0x8000 | (n >> 16), n & 0xffff)

def patch_manifest(data):
    strings, is_utf8, flags = parse_pool(data)
    repl = {'com.valvesoftware.source': NEW_PKG, '1.17.25': NEW_VER}
    hit = 0
    for i, s in enumerate(strings):
        if s in repl:
            strings[i] = repl[s]; hit += 1
    assert hit == 2, f'expected both package+versionName in pool, hit={hit}'
    body = build_pool(strings, is_utf8, flags)

    # rebuild the rest of the chunks after the pool
    o = 8
    rest = b''
    while o < len(data):
        ctype, hsize, csize = struct.unpack_from('<HHI', data, o)
        if csize == 0:
            break
        chunk = data[o:o + csize]
        if ctype != 0x0001:
            # patch versionCode int attribute inside START_ELEMENT chunks
            chunk = bytearray(chunk)
            patch_version_code(chunk, strings)
            rest += bytes(chunk)
        o += csize
    out = bytearray(data[:8] + body + rest)
    struct.pack_into('<I', out, 4, len(out))  # fix outer RES_XML_TYPE size
    return bytes(out)

def patch_version_code(chunk, strings):
    """Find android:versionCode attr in START_ELEMENT chunks and set value."""
    o = 0
    while o + 8 <= len(chunk):
        ctype, hsize, csize = struct.unpack_from('<HHI', chunk, o)
        if csize == 0:
            break
        if ctype == 0x0102:  # START_ELEMENT
            name_idx = struct.unpack_from('<I', chunk, o + 20)[0]
            # attributes begin at o + 16 + attrStart (attribute offset field at o+24)
            attr_start = struct.unpack_from('<H', chunk, o + 24)[0]
            nattr = struct.unpack_from('<H', chunk, o + 28)[0]
            if name_idx < len(strings) and strings[name_idx] == 'manifest':
                for i in range(nattr):
                    a = o + 16 + attr_start + i * 20
                    nm = struct.unpack_from('<I', chunk, a + 4)[0]
                    if nm < len(strings) and strings[nm] == 'versionCode':
                        dtype = chunk[a + 15]
                        assert dtype == 0x10, f'versionCode not INT: {dtype:#x}'
                        struct.pack_into('<I', chunk, a + 16, NEW_CODE)
        o += csize
    return chunk

# ---------------- assemble ----------------

zin = zipfile.ZipFile(STOCK)
man = patch_manifest(zin.read('AndroidManifest.xml'))

with zipfile.ZipFile(OUT_RAW, 'w') as zout:
    # manifest first, then arsc, res, assets, lib (arm64 only), dex
    zout.writestr(zipfile.ZipInfo('AndroidManifest.xml'), man, zipfile.ZIP_DEFLATED)
    for info in zin.infolist():
        n = info.filename
        if n == 'AndroidManifest.xml' or n.startswith('META-INF/'):
            continue
        if n.startswith('lib/armeabi-v7a/'):
            continue
        ct = info.compress_type  # preserve stock compression
        data = zin.read(n)
        zi = zipfile.ZipInfo(n, date_time=info.date_time)
        zi.compress_type = ct
        zi.external_attr = info.external_attr
        zout.writestr(zi, data, ct)

print('unsigned written:', os.path.getsize(OUT_RAW), 'bytes')
subprocess.run([f'{BT}/zipalign', '-f', '4', OUT_RAW, OUT_ALIGNED], check=True)
subprocess.run([f'{BT}/apksigner', 'sign', '--ks', KEY, '--ks-pass', 'pass:halfsource',
                '--key-pass', 'pass:halfsource', '--ks-key-alias', 'halfsource',
                '--out', OUT_SIGNED, OUT_ALIGNED], check=True)
subprocess.run([f'{BT}/apksigner', 'verify', '--print-certs', OUT_SIGNED], check=True)
print('signed:', OUT_SIGNED, os.path.getsize(OUT_SIGNED), 'bytes')
