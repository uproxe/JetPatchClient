"""Copy the exact compressed resource bytes shared by the client and the signed APK."""
import hashlib
from pathlib import Path
import struct
import sys
import zipfile

src, dst = map(Path, sys.argv[1:])
with zipfile.ZipFile(src) as z, src.open("rb") as f:
    item = z.getinfo("assets/car_black_settings.bin")
    f.seek(item.header_offset + 26)
    name, extra = struct.unpack("<HH", f.read(4))
    f.seek(name + extra, 1)
    data = f.read(item.compress_size)
if len(data) != 21079995 or hashlib.sha256(data).hexdigest() != "ac949828976b02e417073efc1868bc4f83635306e184cd49b8d04bbb23f46f78":
    sys.exit("APK не содержит ресурс для JPD1")
dst.parent.mkdir(parents=True, exist_ok=True)
dst.write_bytes(data)
