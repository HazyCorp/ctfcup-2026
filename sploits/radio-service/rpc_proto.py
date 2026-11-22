"""Hand-rolled binary-RPC client, Python port of proto/rpc.hpp +
proto/framing.hpp -- used by exploit PoCs to talk to internal services
directly, like an attacker who extracted the cluster secret and
reverse-engineered the protocol from the Front binary.

Not shipped anywhere -- tests/exploits/ only.
"""
import hashlib
import hmac
import socket
import struct

MAGIC = 0x41443150
PROTO_VER = 1

SERVICE_AUTH = 1
SERVICE_SOCIAL = 2
SERVICE_PLAYLIST = 3
SERVICE_COMMENT = 4
SERVICE_STREAM = 5

HEADER_FMT = "<IHHHHIQ32s"
HEADER_LEN = struct.calcsize(HEADER_FMT)
SIGNED_LEN = 24  # magic+proto_ver+service_id+opcode+flags+payload_len+request_id

assert HEADER_LEN == 56


def _sign(secret: bytes, header_signed_part: bytes, payload: bytes) -> bytes:
    return hmac.new(secret, header_signed_part + payload, hashlib.sha256).digest()


def build_frame(secret: bytes, service_id: int, opcode: int, payload: bytes,
                 flags: int = 0, request_id: int = 1) -> bytes:
    signed_part = struct.pack("<IHHHHIQ", MAGIC, PROTO_VER, service_id, opcode, flags,
                              len(payload), request_id)
    mac = _sign(secret, signed_part, payload)
    return signed_part + mac + payload


def recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = b""
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise ConnectionError("short read")
        buf += chunk
    return buf


def rpc_call(host: str, port: int, secret: bytes, service_id: int, opcode: int,
             payload: bytes, flags: int = 0, request_id: int = 1, timeout: float = 5.0):
    frame = build_frame(secret, service_id, opcode, payload, flags, request_id)
    with socket.create_connection((host, port), timeout=timeout) as s:
        s.sendall(frame)
        header = recv_exact(s, HEADER_LEN)
        magic, proto_ver, sid, opc, flg, plen, rid, mac = struct.unpack(HEADER_FMT, header)
        resp_payload = recv_exact(s, plen) if plen else b""
    return {
        "magic": magic, "proto_ver": proto_ver, "service_id": sid, "opcode": opc,
        "flags": flg, "payload_len": plen, "request_id": rid,
    }, resp_payload


def fixed(s: str, n: int) -> bytes:
    b = s.encode()[:n]
    return b + b"\x00" * (n - len(b))
