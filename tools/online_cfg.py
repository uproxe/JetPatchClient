#!/usr/bin/env python3
"""Writes the update server address and certificate pin into OnlineConfig.java (masked, see OnlineConfig.unmask).

usage: online_cfg.py <OnlineConfig.java> <https://host:port> <pin>
"""
import random
import re
import sys


def mask(text, key):
    out = []
    for i, ch in enumerate(text.encode('ascii')):
        k = (key >> ((i & 3) * 8)) & 0xff
        out.append(ch ^ k ^ ((i * 31 + 7) & 0xff))
    return out


def main():
    path, url, pin = sys.argv[1], sys.argv[2].rstrip('/'), sys.argv[3].strip()
    if not re.match(r'^https://[A-Za-z0-9.\-\[\]:]+$', url):
        sys.exit('JPS_URL: нужен адрес вида https://1.2.3.4:8743')
    if not re.match(r'^[A-Za-z0-9+/]{43}=$', pin):
        sys.exit('JPS_PIN: нужен пин из «jetpatchserv pin» (44 знака base64)')
    key = random.SystemRandom().randrange(1, 1 << 31)
    src = open(path, encoding='utf-8').read()

    def arr(values):
        return '{' + ', '.join(str(v) for v in values) + '}'
    src = re.sub(r'static final int K = [^;]*;', 'static final int K = %d;' % key, src, count=1)
    src = re.sub(r'static final int\[\] A = \{[^}]*\};', 'static final int[] A = %s;' % arr(mask(url, key)), src, count=1)
    src = re.sub(r'static final int\[\] P = \{[^}]*\};', 'static final int[] P = %s;' % arr(mask(pin, key ^ 0x2c6b19d3)), src,
                 count=1)
    open(path, 'w', encoding='utf-8').write(src)


if __name__ == '__main__':
    main()
