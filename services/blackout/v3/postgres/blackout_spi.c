#include "blackout_native.h"
#include "executor/spi.h"
#include "nodes/parsenodes.h"
#include "utils/memutils.h"

/* Fixed internal statements only. Plans are backend-local, never request data.
 * SPI invalidates them on schema changes; no authorization results are cached. */
typedef struct plan_entry {
    char *sql;
    SPIPlanPtr plan;
    struct plan_entry *next;
} plan_entry;

static plan_entry *plans;

Jsonb *bo_query(const char *sql, int count, Oid *types, Datum *values, const char *nulls)
{
    MemoryContext caller = CurrentMemoryContext;
    plan_entry *entry;
    Jsonb *result = NULL;
    bool isnull;

    SPI_connect();
    for (entry = plans; entry; entry = entry->next)
        if (!strcmp(entry->sql, sql))
            break;
    if (!entry) {
        /* These are fixed primary-key lookups and procedure entrypoints; their
         * plans do not depend on a particular user's IDs. */
        SPIPlanPtr plan = SPI_prepare_cursor(sql, count, types, CURSOR_OPT_GENERIC_PLAN);
        if (!plan || SPI_keepplan(plan) != 0)
            elog(ERROR, "could not prepare blackout statement");
        entry = MemoryContextAllocZero(TopMemoryContext, sizeof(*entry));
        entry->sql = MemoryContextStrdup(TopMemoryContext, sql);
        entry->plan = plan;
        entry->next = plans;
        plans = entry;
    }

    if (SPI_execute_plan(entry->plan, values, nulls, false, 0) < 0)
        elog(ERROR, "could not execute blackout statement");
    if (SPI_tuptable && SPI_processed) {
        Datum value = SPI_getbinval(SPI_tuptable->vals[0], SPI_tuptable->tupdesc, 1, &isnull);
        if (!isnull) {
            MemoryContext previous = MemoryContextSwitchTo(caller);
            result = DatumGetJsonbPCopy(value);
            MemoryContextSwitchTo(previous);
        }
    }
    SPI_finish();
    return result;
}

static JsonbValue *field(Jsonb *object, const char *key)
{
    if (!object || !JB_ROOT_IS_OBJECT(object))
        return NULL;
    return getKeyJsonValueFromContainer(&object->root, key, strlen(key), NULL);
}

Jsonb *bo_object(Jsonb *object, const char *key)
{
    JsonbValue *value = field(object, key);
    return value && value->type == jbvBinary ? JsonbValueToJsonb(value) : NULL;
}

char *bo_text(Jsonb *object, const char *key)
{
    JsonbValue *value = field(object, key);
    return value && value->type == jbvString
               ? pnstrdup(value->val.string.val, value->val.string.len)
               : NULL;
}

bool bo_bool(Jsonb *object, const char *key)
{
    JsonbValue *value = field(object, key);
    return value && value->type == jbvBool && value->val.boolean;
}

bool bo_has(Jsonb *object, const char *key, const char *value)
{
    Jsonb *array = bo_object(object, key);
    return array && value &&
           DatumGetBool(DirectFunctionCall2(jsonb_exists, JsonbPGetDatum(array),
                                            CStringGetTextDatum(value)));
}

bool bo_visible(Jsonb *member, const char *district)
{
    return bo_bool(member, "all_districts") || bo_has(member, "district_ids", district);
}

void bo_fail(int status, const char *code, const char *message)
{
    /* All three arguments are internal constants, never user strings. */
    ereport(ERROR,
            (errcode(ERRCODE_RAISE_EXCEPTION), errmsg("%s", code),
             errdetail("{\"status\":%d,\"body\":{\"error\":{\"code\":\"%s\",\"message\":\"%s\"}}}",
                       status, code, message ? message : code)));
    pg_unreachable();
}
