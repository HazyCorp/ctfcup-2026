#include "blackout_native.h"

PG_FUNCTION_INFO_V1(blackout_response);

Datum blackout_response(PG_FUNCTION_ARGS)
{
    JsonbParseState *state = NULL;
    JsonbValue key, value, *out;
    pushJsonbValue(&state, WJB_BEGIN_OBJECT, NULL);
    key.type = jbvString;
    key.val.string.val = "body";
    key.val.string.len = 4;
    pushJsonbValue(&state, WJB_KEY, &key);
    if (PG_ARGISNULL(0))
        value.type = jbvNull;
    else
        JsonbToJsonbValue(PG_GETARG_JSONB_P(0), &value);
    pushJsonbValue(&state, WJB_VALUE, &value);

    key.val.string.val = "status";
    key.val.string.len = 6;
    pushJsonbValue(&state, WJB_KEY, &key);
    if (PG_ARGISNULL(1))
        value.type = jbvNull;
    else {
        value.type = jbvNumeric;
        value.val.numeric = DatumGetNumeric(DirectFunctionCall1(int4_numeric, PG_GETARG_DATUM(1)));
    }
    pushJsonbValue(&state, WJB_VALUE, &value);
    out = pushJsonbValue(&state, WJB_END_OBJECT, NULL);
    PG_RETURN_JSONB_P(JsonbValueToJsonb(out));
}
