#include "blackout_native.h"
#include "access/htup_details.h"
#include "funcapi.h"

PG_FUNCTION_INFO_V1(blackout_http);

Datum blackout_http(PG_FUNCTION_ARGS)
{
    Jsonb *result;
    JsonbValue *body;
    TupleDesc descriptor;
    Datum values[2];
    bool nulls[] = {false, true};

    if (PG_ARGISNULL(0))
        bo_fail(400, "invalid_input", NULL);
    if (get_call_result_type(fcinfo, NULL, &descriptor) != TYPEFUNC_COMPOSITE)
        elog(ERROR, "invalid blackout HTTP result type");
    descriptor = BlessTupleDesc(descriptor);

    result = DatumGetJsonbP(DirectFunctionCall1(blackout_route, PG_GETARG_DATUM(0)));
    body = getKeyJsonValueFromContainer(&result->root, "body", 4, NULL);

    if (body) {
        StringInfoData text;
        JsonbContainer *container;
        int estimate;

        if (body->type == jbvBinary) {
            container = body->val.binary.data;
            estimate = body->val.binary.len;
        } else {
            Jsonb *scalar = JsonbValueToJsonb(body);
            container = &scalar->root;
            estimate = VARSIZE(scalar);
        }

        /* Serialize directly into a text datum. Large representations need no
         * intermediate JSONB body copy or second complete text allocation. */
        initStringInfo(&text);
        text.len = VARHDRSZ;
        text.data[text.len] = '\0';
        JsonbToCString(&text, container, estimate);
        SET_VARSIZE(text.data, text.len);
        values[1] = PointerGetDatum(text.data);
        nulls[1] = false;
        result = DatumGetJsonbP(
            DirectFunctionCall2(jsonb_delete, JsonbPGetDatum(result), CStringGetTextDatum("body")));
    } else {
        values[1] = (Datum)0;
    }

    values[0] = JsonbPGetDatum(result);
    PG_RETURN_DATUM(HeapTupleGetDatum(heap_form_tuple(descriptor, values, nulls)));
}
