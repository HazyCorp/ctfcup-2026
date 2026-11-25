import ctypes
import hashlib
import secrets
from pathlib import Path

PBKDF2_ITERATIONS = 120_000

_LIB = ctypes.CDLL(
    str(Path(__file__).resolve().parent.parent / "lib" / "libwsauth_x86_64.so")
)
_LIB.wsa_digest_hex.argtypes = [ctypes.c_char_p, ctypes.c_char_p]
_LIB.wsa_digest_hex.restype = None


def new_salt() -> str:
    return secrets.token_hex(16)


def hash_password(password: str, salt_hex: str) -> str:
    return hashlib.pbkdf2_hmac(
        "sha256", password.encode(), bytes.fromhex(salt_hex), PBKDF2_ITERATIONS
    ).hex()


def session_token(username: str) -> str:
    out = ctypes.create_string_buffer(65)
    _LIB.wsa_digest_hex(username.encode(), out)
    return out.value.decode()


def new_context() -> str:
    return "wsc_" + secrets.token_hex(16)
