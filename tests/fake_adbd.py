#!/usr/bin/env python3
"""adbd for the installer checks: CNXN with key authentication (signature checked against keys allowed earlier, a new
public key is "allowed on screen" at once), shell service that runs "su 0 sh -c '...'" here as plain sh, with
/data/local/tmp/winpatch moved into a test folder, getprop of the VIN, and a pm that "installs" by copying.

usage: fake_adbd.py <port> <workdir> <vin> <log>
"""
import base64
import hashlib
import os
import socket
import struct
import subprocess
import sys
import threading

CNXN, AUTH, OPEN, OKAY, CLSE, WRTE = 0x4e584e43, 0x48545541, 0x4e45504f, 0x59414b4f, 0x45534c43, 0x45545257
SHA1_INFO = bytes([0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14])

port, work, vin, logpath = int(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4]
allowed = []  # (n, e)
lock = threading.Lock()


def log(s):
    with lock:
        with open(logpath, 'a') as f:
            f.write(s + '\n')


def send(c, cmd, a0, a1, data=b''):
    c.sendall(struct.pack('<6I', cmd, a0, a1, len(data), sum(data) & 0xffffffff, cmd ^ 0xffffffff) + data)


def recv_exact(c, n):
    b = b''
    while len(b) < n:
        x = c.recv(n - len(b))
        if not x:
            raise EOFError
        b += x
    return b


def recv(c):
    cmd, a0, a1, ln, _, magic = struct.unpack('<6I', recv_exact(c, 24))
    assert magic == cmd ^ 0xffffffff, 'magic'
    return cmd, a0, a1, recv_exact(c, ln) if ln else b''


def verify(n, e, token, sig):
    k = (n.bit_length() + 7) // 8
    m = pow(int.from_bytes(sig, 'big'), e, n).to_bytes(k, 'big')
    t = SHA1_INFO + token
    expected = b'\x00\x01' + b'\xff' * (k - len(t) - 3) + b'\x00' + t
    return m == expected


def parse_public(payload):
    text = payload.rstrip(b'\0').decode()
    b64, name = text.split(' ', 1)
    raw = base64.b64decode(b64)
    assert len(raw) == 524, 'key size'
    words, n0inv = struct.unpack('<II', raw[:8])
    n = int.from_bytes(raw[8:264], 'little')
    rr = int.from_bytes(raw[264:520], 'little')
    e = struct.unpack('<I', raw[520:524])[0]
    assert words == 64
    assert (n0inv * n) % (1 << 32) == (1 << 32) - 1, 'n0inv'
    assert rr == pow(2, 4096, n), 'rr'
    return n, e, name


def run_shell(cmd):
    if cmd.startswith("su 0 sh -c '") and cmd.endswith("'"):
        cmd = cmd[len("su 0 sh -c '"):-1]
    cmd = cmd.replace('/data/local/tmp/winpatch', os.path.join(work, 'wp'))
    log('run ' + cmd[:200])
    if cmd.startswith('sh ') and os.path.isfile(cmd[3:].strip()):
        # scripts written through base64 carry the device paths inside: move them as well
        script = cmd[3:].strip()
        for f in (script, os.path.join(work, 'wp', 'update.job')):
            if os.path.isfile(f):
                body = open(f).read().replace('/data/local/tmp/winpatch', os.path.join(work, 'wp'))
                open(f, 'w').write(body)
    if cmd.startswith('getprop persist.adayo.vinConfig'):
        return (vin + '\n').encode()
    env = dict(os.environ, PATH=os.path.join(work, 'bin') + ':' + os.environ.get('PATH', ''))
    p = subprocess.run(['/bin/sh', '-c', cmd], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=env)
    # paths in the answer are those of the head unit again
    return p.stdout.replace(os.path.join(work, 'wp').encode(), b'/data/local/tmp/winpatch')


def serve(c):
    try:
        cmd, a0, a1, data = recv(c)
        assert cmd == CNXN
        token = os.urandom(20)
        send(c, AUTH, 1, 0, token)
        while True:
            cmd, a0, a1, data = recv(c)
            assert cmd == AUTH
            if a0 == 2:
                if any(verify(n, e, token, data) for n, e in allowed):
                    log('auth signature ok')
                    break
                log('auth signature unknown')
                token = os.urandom(20)
                send(c, AUTH, 1, 0, token)
            elif a0 == 3:
                n, e, name = parse_public(data)
                allowed.append((n, e))
                log('auth public key allowed: ' + name)
                break
        send(c, CNXN, 0x01000001, 256 * 1024, b'device::features=shell_v2\0')
        while True:
            cmd, a0, a1, data = recv(c)
            if cmd == OPEN:
                local = a0
                service = data.rstrip(b'\0').decode()
                remote = 1000 + local
                send(c, OKAY, remote, local)
                out = run_shell(service[len('shell:'):]) if service.startswith('shell:') else b''
                for i in range(0, len(out), 4096):
                    send(c, WRTE, remote, local, out[i:i + 4096])
                    r = recv(c)
                    assert r[0] == OKAY
                send(c, CLSE, remote, local)
                r = recv(c)
                assert r[0] == CLSE
    except (EOFError, ConnectionResetError, BrokenPipeError):
        pass
    except Exception as ex:
        log('error ' + repr(ex))
    finally:
        c.close()


s = socket.socket()
s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
s.bind(('127.0.0.1', port))
s.listen(8)
log('listening')
while True:
    conn, _ = s.accept()
    threading.Thread(target=serve, args=(conn,), daemon=True).start()
