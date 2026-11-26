#include "postgres.h"
#include "fmgr.h"
#include "varatt.h"
#include "utils/builtins.h"
#include "blackout_native.h"
#include <sodium.h>

PG_MODULE_MAGIC;

#define PASSWORD_MEMORY (19U * 1024U * 1024U)
#define PASSWORD_PASSES 2U
#define PASSWORD_PREFIX "$argon2id$v=19$m=19456,t=2,p=1$"
#define PREVIOUS_PASSWORD_PREFIX "$argon2id$v=19$m=4096,t=1,p=1$"
#define LEGACY_PASSWORD_PREFIX "$argon2id$v=19$m=256,t=1,p=1$"

void _PG_init(void);
PG_FUNCTION_INFO_V1(blackout_password_hash);
PG_FUNCTION_INFO_V1(blackout_password_verify);
PG_FUNCTION_INFO_V1(blackout_password_needs_rehash);

void _PG_init(void)
{
    if (sodium_init() < 0)
        ereport(ERROR, (errmsg("could not initialize password hashing")));
    blackout_log_init();
    blackout_wal_init();
}

Datum blackout_password_hash(PG_FUNCTION_ARGS)
{
    text *password = PG_GETARG_TEXT_PP(0);
    size_t size = VARSIZE_ANY_EXHDR(password);
    char encoded[crypto_pwhash_STRBYTES];

    if (size > 72)
        ereport(ERROR, (errcode(ERRCODE_INVALID_PARAMETER_VALUE), errmsg("password is too long")));

    if (crypto_pwhash_str_alg(encoded, VARDATA_ANY(password), size, PASSWORD_PASSES,
                              PASSWORD_MEMORY, crypto_pwhash_ALG_ARGON2ID13) != 0)
        ereport(ERROR, (errcode(ERRCODE_OUT_OF_MEMORY), errmsg("password hashing failed")));

    PG_RETURN_TEXT_P(cstring_to_text(encoded));
}

Datum blackout_password_verify(PG_FUNCTION_ARGS)
{
    text *password = PG_GETARG_TEXT_PP(0);
    text *stored = PG_GETARG_TEXT_PP(1);
    size_t size = VARSIZE_ANY_EXHDR(password);
    size_t stored_size = VARSIZE_ANY_EXHDR(stored);
    char encoded[crypto_pwhash_STRBYTES];

    /* Only our generated formats are accepted: stored parameters cannot request
     * unbounded memory or CPU. Legacy bcrypt is handled by the SQL wrapper. */
    if (size > 72 || stored_size >= sizeof(encoded))
        PG_RETURN_BOOL(false);

    if (!(stored_size >= sizeof(PASSWORD_PREFIX) - 1 &&
          memcmp(VARDATA_ANY(stored), PASSWORD_PREFIX, sizeof(PASSWORD_PREFIX) - 1) == 0) &&
        !(stored_size >= sizeof(PREVIOUS_PASSWORD_PREFIX) - 1 &&
          memcmp(VARDATA_ANY(stored), PREVIOUS_PASSWORD_PREFIX,
                 sizeof(PREVIOUS_PASSWORD_PREFIX) - 1) == 0) &&
        !(stored_size >= sizeof(LEGACY_PASSWORD_PREFIX) - 1 &&
          memcmp(VARDATA_ANY(stored), LEGACY_PASSWORD_PREFIX, sizeof(LEGACY_PASSWORD_PREFIX) - 1) ==
              0))
        PG_RETURN_BOOL(false);

    memcpy(encoded, VARDATA_ANY(stored), stored_size);
    encoded[stored_size] = '\0';

    PG_RETURN_BOOL(crypto_pwhash_str_verify(encoded, VARDATA_ANY(password), size) == 0);
}

Datum blackout_password_needs_rehash(PG_FUNCTION_ARGS)
{
    char *encoded = text_to_cstring(PG_GETARG_TEXT_PP(0));

    /* Called only after verification. A legacy bcrypt hash also needs upgrading. */
    PG_RETURN_BOOL(crypto_pwhash_str_needs_rehash(encoded, PASSWORD_PASSES, PASSWORD_MEMORY) != 0);
}
