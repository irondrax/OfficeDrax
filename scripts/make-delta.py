#!/usr/bin/env python3
"""
Delta-Update für OfficeDrax: beschreibt die neue APK als Folge von
  „Bytes aus der alten APK kopieren“ und „neue Bytes“.

Verglichen wird auf Ebene der ZIP-Einträge: Ist ein Eintrag (Name, Größe, CRC der
komprimierten Daten) in der alten APK unverändert, werden seine Daten von dort kopiert.
Alles andere (geänderte Einträge, ZIP-Köpfe, Signaturblock, Inhaltsverzeichnis) steht im
Patch. Die App baut damit Byte für Byte dieselbe, signierte APK nach und prüft die
SHA-256-Summe, bevor sie installiert.

Format (gzip-komprimiert, Zahlen big-endian):
  "ODP1"  u32 Länge  JSON {"from": alt, "to": neu, "size": Bytes, "sha256": hex}
  dann Befehle:  'C' u64 Offset u64 Länge  |  'L' u64 Länge + Bytes  |  'E'

Aufruf:  make-delta.py ALT.apk NEU.apk VON_CODE NACH_CODE AUSGABE.odpatch
"""
import gzip
import hashlib
import json
import os
import struct
import sys
import zipfile
import zlib


def entries(path):
    """Name → (Datenbeginn, komprimierte Länge, CRC der komprimierten Bytes)."""
    out = {}
    with open(path, 'rb') as f, zipfile.ZipFile(path) as z:
        for i in z.infolist():
            f.seek(i.header_offset)
            h = f.read(30)
            n, e = struct.unpack('<HH', h[26:30])
            start = i.header_offset + 30 + n + e
            f.seek(start)
            data = f.read(i.compress_size)
            out[i.filename] = (start, i.compress_size, zlib.crc32(data))
    return out


def make(old_path, new_path, from_code, to_code, out_path):
    old = entries(old_path)
    new = entries(new_path)
    size = os.path.getsize(new_path)
    # Bereiche der neuen Datei der Reihe nach: kopierbar (alt_offset) oder neu (None)
    spans = []
    for name, (start, length, crc) in sorted(new.items(), key=lambda kv: kv[1][0]):
        o = old.get(name)
        if o and o[1] == length and o[2] == crc and length > 0:
            spans.append((start, length, o[0]))
    ops = []
    pos = 0
    for start, length, src in spans:
        if start > pos:
            ops.append(('L', pos, start - pos))
        ops.append(('C', src, length))
        pos = start + length
    if pos < size:
        ops.append(('L', pos, size - pos))

    sha = hashlib.sha256(open(new_path, 'rb').read()).hexdigest()
    head = json.dumps({'from': from_code, 'to': to_code, 'size': size, 'sha256': sha}).encode()
    with open(new_path, 'rb') as nf, gzip.open(out_path, 'wb', compresslevel=9) as out:
        out.write(b'ODP1' + struct.pack('>I', len(head)) + head)
        for op in ops:
            if op[0] == 'C':
                out.write(b'C' + struct.pack('>QQ', op[1], op[2]))
            else:
                nf.seek(op[1])
                out.write(b'L' + struct.pack('>Q', op[2]))
                out.write(nf.read(op[2]))
        out.write(b'E')
    return sha, size, sum(op[2] for op in ops if op[0] == 'L')


def apply(old_path, patch_path):
    """Patch anwenden (zur Prüfung in der CI – dieselbe Logik wie in der App)."""
    h = hashlib.sha256()
    total = 0
    with open(old_path, 'rb') as old, gzip.open(patch_path, 'rb') as p:
        assert p.read(4) == b'ODP1'
        (n,) = struct.unpack('>I', p.read(4))
        meta = json.loads(p.read(n))
        while True:
            op = p.read(1)
            if op == b'E':
                break
            if op == b'C':
                off, length = struct.unpack('>QQ', p.read(16))
                old.seek(off)
                while length:
                    chunk = old.read(min(length, 1 << 20))
                    h.update(chunk)
                    total += len(chunk)
                    length -= len(chunk)
            elif op == b'L':
                (length,) = struct.unpack('>Q', p.read(8))
                while length:
                    chunk = p.read(min(length, 1 << 20))
                    h.update(chunk)
                    total += len(chunk)
                    length -= len(chunk)
            else:
                raise ValueError('unbekannter Befehl %r' % op)
    return meta, h.hexdigest(), total


if __name__ == '__main__':
    old_apk, new_apk, frm, to, out = sys.argv[1:6]
    sha, size, literal = make(old_apk, new_apk, int(frm), int(to), out)
    meta, got, total = apply(old_apk, out)
    if got != sha or total != size:
        os.remove(out)
        sys.exit('Patch %s ergibt nicht dieselbe APK' % out)
    print('%s: %.2f MB (neue Bytes %.2f MB) statt %.1f MB' % (
        os.path.basename(out), os.path.getsize(out) / 1e6, literal / 1e6, size / 1e6))
