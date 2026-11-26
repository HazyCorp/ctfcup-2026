#include "blackout_native.h"
#include "access/htup_details.h"
#include "funcapi.h"
#include "nodes/parsenodes.h"
#include "utils/inval.h"
#include "utils/memutils.h"
#include "utils/syscache.h"

typedef struct handler_entry {
    const char *name;
    FmgrInfo function;
    struct handler_entry *next;
} handler_entry;

static MemoryContext handler_context;
static handler_entry *handlers;
static bool changed;

static void invalidate_handlers(Datum arg, int cache, uint32 hash)
{
    (void)arg;
    (void)cache;
    (void)hash;
    /* Do not free a currently executing procedure's FmgrInfo. */
    changed = true;
}

Jsonb *bo_handler(const char *name, Jsonb *req, Jsonb *session, Jsonb *member)
{
    LOCAL_FCINFO(fcinfo, 4);
    CallContext context = {T_CallContext, true};
    handler_entry *entry;
    Datum result, body;
    bool isnull;

    if (!handler_context) {
        handler_context =
            AllocSetContextCreate(TopMemoryContext, "blackout handlers", ALLOCSET_SMALL_SIZES);
        CacheRegisterSyscacheCallback(PROCOID, invalidate_handlers, (Datum)0);
    }
    if (changed) {
        MemoryContextReset(handler_context);
        handlers = NULL;
        changed = false;
    }
    for (entry = handlers; entry; entry = entry->next)
        if (!strcmp(entry->name, name))
            break;
    if (!entry) {
        Oid oid = DatumGetObjectId(DirectFunctionCall1(
            regprocedurein, CStringGetDatum(psprintf("portal.%s(jsonb,jsonb,jsonb,jsonb)", name))));
        entry = MemoryContextAllocZero(handler_context, sizeof(*entry));
        entry->name = name; /* Static internal names, never request data. */
        fmgr_info_cxt(oid, &entry->function, handler_context);
        entry->next = handlers;
        handlers = entry;
    }

    /* portal.http already runs with the fixed owner/search_path. Invoke the
     * private procedure directly, retaining PostgreSQL's atomic CALL context
     * and PL/pgSQL semantics, without another SQL executor/tuplestore/copy. */
    InitFunctionCallInfoData(*fcinfo, &entry->function, 4, InvalidOid, (Node *)&context, NULL);
    fcinfo->args[0] = (NullableDatum){JsonbPGetDatum(req), false};
    fcinfo->args[1] = (NullableDatum){session ? JsonbPGetDatum(session) : 0, !session};
    fcinfo->args[2] = (NullableDatum){member ? JsonbPGetDatum(member) : 0, !member};
    fcinfo->args[3] = (NullableDatum){0, true};
    result = FunctionCallInvoke(fcinfo);
    if (fcinfo->isnull)
        elog(ERROR, "blackout handler returned no record");
    body = GetAttributeByNum(DatumGetHeapTupleHeader(result), 1, &isnull);
    if (isnull)
        elog(ERROR, "blackout handler returned no response");
    return DatumGetJsonbP(body);
}
