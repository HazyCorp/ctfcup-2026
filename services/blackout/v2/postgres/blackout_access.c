#include "blackout_native.h"
#include "utils/array.h"
#include "utils/uuid.h"

PG_FUNCTION_INFO_V1(blackout_member);
PG_FUNCTION_INFO_V1(blackout_require_role);
PG_FUNCTION_INFO_V1(blackout_admin);
PG_FUNCTION_INFO_V1(blackout_visible);
PG_FUNCTION_INFO_V1(blackout_district);
PG_FUNCTION_INFO_V1(blackout_crew_only);

Datum blackout_member(PG_FUNCTION_ARGS)
{
    Oid types[] = {UUIDOID, UUIDOID};
    Datum values[] = {PG_GETARG_DATUM(0), PG_GETARG_DATUM(1)};
    char nulls[] = {PG_ARGISNULL(0) ? 'n' : ' ', PG_ARGISNULL(1) ? 'n' : ' '};
    Jsonb *member =
        bo_query("SELECT to_jsonb(ms) "
                 "FROM portal.memberships ms JOIN portal.users u ON u.id=ms.user_id "
                 "WHERE ms.user_id=$1 AND ms.organization_id=$2 AND ms.enabled AND u.enabled",
                 2, types, values, nulls);
    if (!member)
        bo_fail(403, "forbidden", "Нет доступа к организации");
    PG_RETURN_JSONB_P(member);
}

Datum blackout_require_role(PG_FUNCTION_ARGS)
{
    Datum *roles;
    bool *nulls;
    int count, i;
    Jsonb *member = PG_ARGISNULL(0) ? NULL : PG_GETARG_JSONB_P(0);
    if (!PG_ARGISNULL(1)) {
        deconstruct_array(PG_GETARG_ARRAYTYPE_P(1), TEXTOID, -1, false, TYPALIGN_INT, &roles,
                          &nulls, &count);
        for (i = 0; i < count; i++)
            if (!nulls[i] && bo_has(member, "roles", TextDatumGetCString(roles[i])))
                PG_RETURN_VOID();
    }
    bo_fail(403, "forbidden", "Недостаточно прав");
}

Datum blackout_admin(PG_FUNCTION_ARGS)
{
    Jsonb *member = PG_ARGISNULL(0) ? NULL : PG_GETARG_JSONB_P(0);
    if (!bo_has(member, "roles", "org_admin") || !bo_bool(member, "all_districts"))
        bo_fail(403, "forbidden", NULL);
    PG_RETURN_VOID();
}

Datum blackout_visible(PG_FUNCTION_ARGS)
{
    Jsonb *member = PG_ARGISNULL(0) ? NULL : PG_GETARG_JSONB_P(0);
    char *district =
        PG_ARGISNULL(1) ? NULL : DatumGetCString(DirectFunctionCall1(uuid_out, PG_GETARG_DATUM(1)));
    PG_RETURN_BOOL(bo_visible(member, district));
}

Datum blackout_district(PG_FUNCTION_ARGS)
{
    Jsonb *member = PG_ARGISNULL(0) ? NULL : PG_GETARG_JSONB_P(0);
    char *district =
        PG_ARGISNULL(1) ? NULL : DatumGetCString(DirectFunctionCall1(uuid_out, PG_GETARG_DATUM(1)));
    char *organization = bo_text(member, "organization_id");
    Oid types[] = {TEXTOID, UUIDOID};
    Datum values[2];
    if (!district || !organization || !bo_visible(member, district))
        bo_fail(404, "not_found", "Район не найден");
    values[0] = CStringGetTextDatum(organization);
    values[1] = PG_GETARG_DATUM(1);
    if (!bo_query(
            "SELECT '{}'::jsonb FROM portal.districts WHERE id=$2 AND organization_id=$1::uuid", 2,
            types, values, NULL))
        bo_fail(404, "not_found", "Район не найден");
    PG_RETURN_DATUM(PG_GETARG_DATUM(1));
}

Datum blackout_crew_only(PG_FUNCTION_ARGS)
{
    Jsonb *member = PG_ARGISNULL(0) ? NULL : PG_GETARG_JSONB_P(0);
    PG_RETURN_BOOL(bo_has(member, "roles", "crew_lead") && !bo_has(member, "roles", "engineer") &&
                   !bo_has(member, "roles", "dispatcher") &&
                   !bo_has(member, "roles", "senior_dispatcher") &&
                   !bo_has(member, "roles", "org_admin"));
}
