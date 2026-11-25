import hashlib
import secrets

PBKDF2_ITERATIONS = 120_000


def new_salt() -> str:
    return secrets.token_hex(16)


def hash_password(password: str, salt_hex: str) -> str:
    return hashlib.pbkdf2_hmac(
        "sha256", password.encode(), bytes.fromhex(salt_hex), PBKDF2_ITERATIONS
    ).hex()


def session_token(username: str) -> str:
    return hashlib.sha256(username.encode()).hexdigest()


def new_context() -> str:
    return "wsc_" + secrets.token_hex(16)
