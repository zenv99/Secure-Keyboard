#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Make and check Secure Keyboard dictation unlock keys. Pure Python, no packages, no network.

The private signing key lives only on Zen's own computer, in a file outside this repository.
Never commit it, paste it in a chat, or put it in CI.

  python3 unlock_keys.py new-signing-key ~/SecureKeyboard-signing-key.txt
      Makes the private key file (only you can read it) and prints the PUBLIC key for the app.
  python3 unlock_keys.py make ~/SecureKeyboard-signing-key.txt ORDER-ID
      Prints one unlock key for a buyer. ORDER-ID is any short note: a Stripe or BTCPay order id.
  python3 unlock_keys.py check PUBLIC-KEY UNLOCK-KEY
      Says whether an unlock key is valid for that public key.
"""
import base64
import hashlib
import os
import stat
import sys

P = 2**255 - 19
Q = 2**252 + 27742317777372353535851937790883648493
D = (-121665 * pow(121666, P - 2, P)) % P
SQRT_M1 = pow(2, (P - 1) // 4, P)
PRODUCT = "SKD1:"  # dictation unlock, version 1


def _add(a, b):
    x1, y1, z1, t1 = a
    x2, y2, z2, t2 = b
    A = (y1 - x1) * (y2 - x2) % P
    B = (y1 + x1) * (y2 + x2) % P
    C = 2 * t1 * t2 * D % P
    Dd = 2 * z1 * z2 % P
    E, F, G, H = B - A, Dd - C, Dd + C, B + A
    return (E * F % P, G * H % P, F * G % P, E * H % P)


def _mul(s, pt):
    acc = (0, 1, 1, 0)
    while s > 0:
        if s & 1:
            acc = _add(acc, pt)
        pt = _add(pt, pt)
        s >>= 1
    return acc


def _recover_x(y, sign):
    if y >= P:
        return None
    x2 = (y * y - 1) * pow(D * y * y + 1, P - 2, P) % P
    if x2 == 0:
        return None if sign else 0
    x = pow(x2, (P + 3) // 8, P)
    if (x * x - x2) % P != 0:
        x = x * SQRT_M1 % P
    if (x * x - x2) % P != 0:
        return None
    if (x & 1) != sign:
        x = P - x
    return x


_GY = 4 * pow(5, P - 2, P) % P
_GX = _recover_x(_GY, 0)
G = (_GX, _GY, 1, _GX * _GY % P)


def _compress(pt):
    zinv = pow(pt[2], P - 2, P)
    x, y = pt[0] * zinv % P, pt[1] * zinv % P
    return int.to_bytes(y | ((x & 1) << 255), 32, "little")


def _decompress(b):
    if len(b) != 32:
        return None
    y = int.from_bytes(b, "little")
    sign = y >> 255
    y &= (1 << 255) - 1
    x = _recover_x(y, sign)
    return None if x is None else (x, y, 1, x * y % P)


def _h(*parts):
    return int.from_bytes(hashlib.sha512(b"".join(parts)).digest(), "little")


def _expand(seed):
    h = hashlib.sha512(seed).digest()
    a = int.from_bytes(h[:32], "little")
    a &= (1 << 254) - 8
    a |= 1 << 254
    return a, h[32:]


def public_key(seed):
    a, _ = _expand(seed)
    return _compress(_mul(a, G))


def sign(seed, msg):
    a, prefix = _expand(seed)
    A = _compress(_mul(a, G))
    r = _h(prefix, msg) % Q
    R = _compress(_mul(r, G))
    s = (r + _h(R, A, msg) * a) % Q
    return R + int.to_bytes(s, 32, "little")


def verify(pub, msg, sig):
    if len(pub) != 32 or len(sig) != 64:
        return False
    A = _decompress(pub)
    R = _decompress(sig[:32])
    if A is None or R is None:
        return False
    s = int.from_bytes(sig[32:], "little")
    if s >= Q:
        return False
    k = _h(sig[:32], pub, msg) % Q
    return _compress(_mul(s, G)) == _compress(_add(R, _mul(k, A)))


def _b64(b):
    return base64.urlsafe_b64encode(b).decode().rstrip("=")


def _unb64(s):
    return base64.urlsafe_b64decode(s + "=" * (-len(s) % 4))


def make_key(seed, order_id):
    payload = (PRODUCT + order_id).encode()
    return "SK1-" + _b64(payload) + "." + _b64(sign(seed, payload))


def check_key(pub, key):
    key = "".join(key.split())
    if not key.startswith("SK1-") or "." not in key:
        return False
    body, sig = key[4:].split(".", 1)
    try:
        payload, signature = _unb64(body), _unb64(sig)
    except Exception:
        return False
    return payload.startswith(PRODUCT.encode()) and verify(pub, payload, signature)


def _read_seed(path):
    raw = open(os.path.expanduser(path)).read().strip()
    seed = _unb64(raw)
    if len(seed) != 32:
        sys.exit("That file is not a signing key.")
    return seed


def _main(argv):
    if len(argv) == 3 and argv[1] == "new-signing-key":
        path = os.path.abspath(os.path.expanduser(argv[2]))
        repo = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
        if path.startswith(repo + os.sep):
            sys.exit("Refusing: keep the signing key outside the repository.")
        if os.path.exists(path):
            sys.exit("Refusing: that file already exists. A second key would orphan every key sold.")
        seed = os.urandom(32)
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, stat.S_IRUSR | stat.S_IWUSR)
        with os.fdopen(fd, "w") as f:
            f.write(_b64(seed) + "\n")
        print("Private signing key saved to " + path + " (keep it safe, never share it).")
        print("PUBLIC key for the app (safe to share):")
        print(_b64(public_key(seed)))
        return 0
    if len(argv) == 4 and argv[1] == "make":
        print(make_key(_read_seed(argv[2]), argv[3]))
        return 0
    if len(argv) == 4 and argv[1] == "check":
        ok = check_key(_unb64(argv[2]), argv[3])
        print("valid" if ok else "NOT valid")
        return 0 if ok else 1
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(_main(sys.argv))
