#ifndef BLACKOUT_DB_H
#define BLACKOUT_DB_H
#include <ngx_config.h>
#include <ngx_core.h>
#include <libpq-fe.h>
#include "blackout_durability.h"

/* Each pool thread owns its libpq connection. Never share one between tasks. */
PGresult *blackout_query(const char *dsn, const char *sql, int count, const char *const *params);
PGresult *blackout_query_checked(const char *dsn, const char *sql, int count,
                                 const char *const *params, const int *lengths, const int *formats,
                                 int (*current)(void *), void *ctx);
char *blackout_error_response(PGresult *result);
int blackout_sign_response(char **response);
int blackout_wal_read(blackout_wal *wal);

#endif
