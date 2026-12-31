"""Apply the public binary delta produced by offline apksigner. No keystore in CI."""
import base64
import hashlib
import json
import pathlib
import sys
import zlib

src, patch, dst = map(pathlib.Path, sys.argv[1:])
data = src.read_bytes()
spec = json.loads(patch.read_text())
if hashlib.sha256(data).hexdigest() != spec['before']:
    raise ValueError('Wrong release input')
out = bytearray()
for item in spec['parts']:
    if isinstance(item, list):
        start, end = item
        out.extend(data[start:end])
    else:
        out.extend(zlib.decompress(base64.b64decode(item)))
if hashlib.sha256(out).hexdigest() != spec['after']:
    raise ValueError('Signed package mismatch')
dst.write_bytes(out)
