#ifndef BLACKOUT_NATIVE_H
#define BLACKOUT_NATIVE_H
#include "postgres.h"
#include "fmgr.h"
#include "utils/jsonb.h"
#include "utils/builtins.h"
#include "utils/fmgrprotos.h"
#include "catalog/pg_type_d.h"

Jsonb *bo_query(const char *sql, int count, Oid *types, Datum *values, const char *nulls);
Jsonb *bo_handler(const char *name, Jsonb *req, Jsonb *session, Jsonb *member);
Jsonb *bo_object(Jsonb *object, const char *key);
char *bo_text(Jsonb *object, const char *key);
bool bo_bool(Jsonb *object, const char *key);
bool bo_has(Jsonb *object, const char *key, const char *value);
bool bo_visible(Jsonb *member, const char *district);
void bo_fail(int status, const char *code, const char *message) pg_attribute_noreturn();
void blackout_log_init(void);
void blackout_wal_init(void);
Datum blackout_route(PG_FUNCTION_ARGS);
#endif
