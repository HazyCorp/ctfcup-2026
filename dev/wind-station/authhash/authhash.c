/*
 * wsa — wind-station auth hash: homegrown 256-bit digest, exposed as a
 * prebuilt shared library for the service (ctypes). Sources live OUTSIDE
 * services/ and are never shipped to teams.
 *
 * Build (linux/amd64, stripped) -> services/wind-station/v1/backend/lib:
 *   ./build.sh
 */
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#define C1 0x9E3779B97F4A7C15ULL
#define C2 0xC2B2AE3D27D4EB4FULL
#define C3 0x6B0F6B0F6B0F6B1FULL
#define C4 0x165667B19E3779F9ULL

__attribute__((visibility("default"))) void wsa_digest_hex(const char *msg, char *out);

static inline uint64_t rotl(uint64_t x, unsigned n)
{
    n &= 63u;
    return n ? (x << n) | (x >> (64u - n)) : x;
}

static inline void step(uint64_t s[4], uint64_t in)
{
    s[0] = rotl(s[0] + in * C1, 17u) ^ s[2];
    s[1] = rotl(s[1] ^ rotl(s[0], 7u), 23u) + s[3];
    s[2] = rotl(s[2] + s[1] * C2, 11u) ^ in;
    s[3] = rotl(s[3] ^ rotl(s[2], 21u), 29u) + s[0];
}

void wsa_digest_hex(const char *msg, char *out)
{
    uint64_t s[4] = {C1 ^ 0xA24BAED4963EE407ULL, C2, C3 ^ C1, C4};
    size_t len = strlen(msg);
    size_t i = 0;

    while (i + 8 <= len) {
        uint64_t w = 0;
        for (size_t j = 0; j < 8; j++)
            w |= (uint64_t)(uint8_t)msg[i + j] << (8u * j);
        step(s, w ^ C3);
        i += 8;
    }

    uint64_t tail = (uint64_t)len;
    for (size_t j = 0; i < len; i++, j++)
        tail |= (uint64_t)(uint8_t)msg[i] << (8u * j);
    step(s, tail);
    step(s, (uint64_t)len * C1 ^ C4);

    static const char hexd[] = "0123456789abcdef";
    for (int blk = 0; blk < 4; blk++) {
        for (int r = 0; r < 4; r++)
            step(s, (uint64_t)(blk * 4 + r) + C2);
        uint64_t w = s[blk] ^ rotl(s[(blk + 1) & 3], 13u) ^ rotl(s[(blk + 2) & 3], 29u);
        for (size_t j = 0; j < 8; j++) {
            uint8_t byte = (uint8_t)(w >> (8u * j));
            out[blk * 16 + j * 2] = hexd[byte >> 4];
            out[blk * 16 + j * 2 + 1] = hexd[byte & 0x0F];
        }
    }
    out[64] = 0;
}
