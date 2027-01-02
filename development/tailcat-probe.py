"""Run only against the temporary TestTailcatInterop fixture, never an installed server.

Use Python in an arm64 Android terminal and pass the path of the extracted
libagoratc.so. Input is hidden. No arguments, output or files contain credentials.
This tests the APK native library, not the Android UI or the Kotlin client.
"""
import ctypes as ct
import getpass
import hashlib
import hmac
import http.client
import json
import os
from pathlib import Path
import secrets
import socket
import sys
import time


def run(path):
    if not sys.stdin.isatty() or not sys.stderr.isatty():
        raise ValueError()
    lib = ct.CDLL(str(Path(path).resolve()))
    lib.AgoraDial.argtypes = (ct.c_char_p, ct.c_int, ct.c_void_p)
    lib.AgoraPath.argtypes = (ct.c_char_p, ct.c_int)
    addr = getpass.getpass("Synthetic route ").strip().encode("ascii")
    api = getpass.getpass("Synthetic API key ").strip().encode("ascii")
    start = time.monotonic()
    for i in range(12):
        nonce = os.urandom(32)
        port = lib.AgoraDial(addr, 14216, nonce)
        if port <= 0:
            raise ValueError()
        with socket.create_connection(("127.0.0.1", port), timeout=22) as conn:
            conn.sendall(nonce)
            if conn.recv(1) != bytes([1]):
                raise ValueError()
            challenge = secrets.token_hex(16)
            request = f"GET /public-key?challenge={challenge} HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n"
            conn.sendall(request.encode("ascii"))
            with http.client.HTTPResponse(conn) as res:
                res.begin()
                if res.status != 200:
                    raise ValueError()
                body = json.loads(res.read(65536))
            if body["challenge"] != challenge:
                raise ValueError()
            proof = f'{body["nonce"]}|conch-handshake-v2|{body["public_key"]}|{challenge}|{body["features"]}'
            mac = hmac.new(api, proof.encode(), hashlib.sha256).hexdigest()
            if not hmac.compare_digest(mac, body["features_signature"]):
                raise ValueError()
        route = ("Unknown", "DERP", "Direct")[lib.AgoraPath(addr, 14216)]
        print(i + 1, round(time.monotonic() - start, 2), "authenticated", route, flush=True)
        time.sleep(1)


if __name__ == "__main__":
    try:
        run(sys.argv[1])
    except Exception:
        sys.exit("Probe failed. Check the fixture, time limit and private input.")
