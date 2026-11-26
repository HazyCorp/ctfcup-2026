#include "blackout_native.h"

PG_FUNCTION_INFO_V1(blackout_workflow_read);
PG_FUNCTION_INFO_V1(blackout_workflow_pending);
PG_FUNCTION_INFO_V1(blackout_workflow_state);

/* Private storage helpers. The callers enforce state transitions and access;
 * only these three fixed tables can be selected, with all values parameterized. */
static const char *workflow_table(text *kind)
{
    char *name = text_to_cstring(kind);
    if (!strcmp(name, "workorder"))
        return "workorders";
    if (!strcmp(name, "switching"))
        return "switching_programs";
    if (!strcmp(name, "planned_outage"))
        return "planned_outages";
    bo_fail(400, "invalid_workflow", NULL);
}

Datum blackout_workflow_read(PG_FUNCTION_ARGS)
{
    const char *table = workflow_table(PG_GETARG_TEXT_PP(0));
    Oid types[] = {UUIDOID, UUIDOID};
    Datum values[] = {PG_GETARG_DATUM(1), PG_GETARG_DATUM(2)};
    Jsonb *row = bo_query(psprintf("SELECT to_jsonb(t) FROM portal.%s t "
                                   "WHERE id=$1 AND organization_id=$2 FOR UPDATE",
                                   table),
                          2, types, values, NULL);
    if (!row)
        PG_RETURN_NULL();
    PG_RETURN_JSONB_P(row);
}

Datum blackout_workflow_pending(PG_FUNCTION_ARGS)
{
    const char *table = workflow_table(PG_GETARG_TEXT_PP(0));
    Oid types[] = {UUIDOID, UUIDOID};
    Datum values[] = {PG_GETARG_DATUM(1), PG_GETARG_DATUM(2)};
    Jsonb *row =
        bo_query(psprintf("UPDATE portal.%s t SET pending_command=$2,"
                          "version=version+1,updated_at=now() WHERE id=$1 RETURNING to_jsonb(t)",
                          table),
                 2, types, values, NULL);
    if (!row)
        PG_RETURN_NULL();
    PG_RETURN_JSONB_P(row);
}

Datum blackout_workflow_state(PG_FUNCTION_ARGS)
{
    const char *table = workflow_table(PG_GETARG_TEXT_PP(0));
    Oid types[] = {UUIDOID, TEXTOID};
    Datum values[] = {PG_GETARG_DATUM(1), PG_GETARG_DATUM(2)};
    bo_query(psprintf("UPDATE portal.%s SET status=$2,pending_command=NULL,"
                      "version=version+1,updated_at=now() WHERE id=$1",
                      table),
             2, types, values, NULL);
    PG_RETURN_VOID();
}
