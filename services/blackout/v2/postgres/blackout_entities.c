#include "blackout_native.h"
#include "utils/uuid.h"

PG_FUNCTION_INFO_V1(blackout_entity);
PG_FUNCTION_INFO_V1(blackout_restoration_entity);

extern Datum blackout_crew_only(PG_FUNCTION_ARGS);

/* Names are a closed, internal set. Values always remain bound parameters.
 * Unlike PL/pgSQL EXECUTE, bo_query reuses each table/lock variant's plan. */
static Jsonb *entity(Jsonb *member, const char *table, Datum id, bool locked)
{
    char *organization = bo_text(member, "organization_id");
    if (!organization)
        bo_fail(404, "not_found", NULL);
    Oid types[] = {UUIDOID, TEXTOID};
    Datum values[] = {id, organization ? CStringGetTextDatum(organization) : 0};
    char nulls[] = {' ', organization ? ' ' : 'n'};
    Jsonb *row = bo_query(psprintf("SELECT to_jsonb(t) FROM portal.%s t "
                                   "LEFT JOIN portal.districts d ON d.id=t.district_id "
                                   "AND d.organization_id=t.organization_id "
                                   "WHERE t.id=$1 AND t.organization_id=$2::uuid "
                                   "AND (t.district_id IS NULL OR d.id IS NOT NULL)%s",
                                   table, locked ? " FOR UPDATE OF t" : ""),
                          2, types, values, nulls);
    if (!row)
        bo_fail(404, "not_found", NULL);
    return row;
}

static void check_district(Jsonb *member, Jsonb *row)
{
    char *district = bo_text(row, "district_id");
    /* The lookup already checked the district's existence and organization.
     * Membership scope still comes from this request's live session lookup. */
    if (district && !bo_visible(member, district))
        bo_fail(404, "not_found", "Район не найден");
}

Datum blackout_entity(PG_FUNCTION_ARGS)
{
    const char *kinds[] = {"asset",    "incident",       "workorder", "switching",
                           "topology", "planned_outage", "shift",     "failed_message"};
    const char *tables[] = {
        "assets",          "incidents", "workorders",     "switching_programs", "topology_versions",
        "planned_outages", "shifts",    "failed_messages"};
    Jsonb *member = PG_ARGISNULL(0) ? NULL : PG_GETARG_JSONB_P(0), *row;
    char *kind = PG_ARGISNULL(1) ? "" : text_to_cstring(PG_GETARG_TEXT_PP(1));
    int i;
    for (i = 0; i < 8; i++)
        if (!strcmp(kind, kinds[i]))
            break;
    if (i == 8)
        bo_fail(400, "invalid_entity", NULL);
    if (PG_ARGISNULL(2))
        bo_fail(404, "not_found", NULL);
    row = entity(member, tables[i], PG_GETARG_DATUM(2), !PG_ARGISNULL(3) && PG_GETARG_BOOL(3));
    check_district(member, row);
    if (i == 2 && DatumGetBool(DirectFunctionCall1(blackout_crew_only, JsonbPGetDatum(member)))) {
        char *assignee = bo_text(row, "assignee_id"), *user = bo_text(member, "user_id");
        if (!assignee || !user || strcmp(assignee, user))
            bo_fail(404, "not_found", NULL);
    }
    PG_RETURN_JSONB_P(row);
}

Datum blackout_restoration_entity(PG_FUNCTION_ARGS)
{
    const char *kinds[] = {"plans", "crews", "vehicles", "materials", "warehouses", "templates"};
    const char *tables[] = {"restoration_plans",      "restoration_crews",
                            "restoration_vehicles",   "restoration_materials",
                            "restoration_warehouses", "restoration_templates"};
    Jsonb *member = PG_ARGISNULL(0) ? NULL : PG_GETARG_JSONB_P(0), *row;
    char *kind = PG_ARGISNULL(1) ? "" : text_to_cstring(PG_GETARG_TEXT_PP(1));
    int i;
    for (i = 0; i < 6; i++)
        if (!strcmp(kind, kinds[i]))
            break;
    if (i == 6 || PG_ARGISNULL(2))
        bo_fail(404, "not_found", NULL);
    row = entity(member, tables[i], PG_GETARG_DATUM(2), !PG_ARGISNULL(3) && PG_GETARG_BOOL(3));
    check_district(member, row);
    PG_RETURN_JSONB_P(row);
}
