#include "blackout_native.h"
#include "utils/timestamp.h"
#include "utils/uuid.h"
#include <sodium.h>

PG_FUNCTION_INFO_V1(blackout_uuid7);

/* RFC 9562 UUIDv7: millisecond timestamp, version/variant and 74 random bits.
 * Neighboring inserts share B-tree pages instead of touching random historical
 * pages. IDs are never credentials; session/reset secrets remain 256-bit tokens. */
Datum blackout_uuid7(PG_FUNCTION_ARGS)
{
    pg_uuid_t *id = palloc(sizeof(*id));
    uint64 millis = (uint64)(GetCurrentTimestamp() / 1000) + UINT64CONST(946684800000);
    int i;

    randombytes_buf(id->data, UUID_LEN);
    for (i = 5; i >= 0; i--) {
        id->data[i] = millis & 0xff;
        millis >>= 8;
    }
    id->data[6] = (id->data[6] & 0x0f) | 0x70;
    id->data[8] = (id->data[8] & 0x3f) | 0x80;
    PG_RETURN_UUID_P(id);
}
