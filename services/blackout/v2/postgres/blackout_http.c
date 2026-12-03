#include "blackout_native.h"
#include "access/htup_details.h"
#include "funcapi.h"

PG_FUNCTION_INFO_V1(blackout_http);

Datum blackout_http(PG_FUNCTION_ARGS)
{
    Jsonb *result;
    JsonbValue *body, *plain, *file;
    TupleDesc descriptor;
    Datum values[2];
    bool nulls[] = {false, true};

    if (PG_ARGISNULL(0))
        bo_fail(400, "invalid_input", NULL);
    if (get_call_result_type(fcinfo, NULL, &descriptor) != TYPEFUNC_COMPOSITE)
        elog(ERROR, "invalid blackout HTTP result type");
    descriptor = BlessTupleDesc(descriptor);

    result = DatumGetJsonbP(DirectFunctionCall1(blackout_route, PG_GETARG_DATUM(0)));
    /* Bound the representation before libpq materializes the complete result.
     * Binary downloads keep their independent 20 MiB HTTP contract. */
    file = getKeyJsonValueFromContainer(&result->root, "base64", 6, NULL);
    if (file && (file->type != jbvString || file->val.string.len > ((20 * 1024 * 1024 + 2) / 3) * 4))
        bo_fail(503, "response_too_large", NULL);
    plain = getKeyJsonValueFromContainer(&result->root, "text", 4, NULL);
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

        if (estimate > 8 * 1024 * 1024)
            bo_fail(503, "response_too_large", NULL);
        /* Serialize directly into a text datum. Large representations need no
         * intermediate JSONB body copy or second complete text allocation. */
        initStringInfo(&text);
        text.len = VARHDRSZ;
        text.data[text.len] = '\0';
        JsonbToCString(&text, container, estimate);
        if (text.len - VARHDRSZ > 4 * 1024 * 1024)
            bo_fail(503, "response_too_large", NULL);
        SET_VARSIZE(text.data, text.len);
        values[1] = PointerGetDatum(text.data);
        nulls[1] = false;
        result = DatumGetJsonbP(
            DirectFunctionCall2(jsonb_delete, JsonbPGetDatum(result), CStringGetTextDatum("body")));
    } else if (plain && plain->type == jbvString) {
        if (plain->val.string.len > 4 * 1024 * 1024)
            bo_fail(503, "response_too_large", NULL);
        values[1] = PointerGetDatum(cstring_to_text_with_len(plain->val.string.val, plain->val.string.len));
        nulls[1] = false;
        result = DatumGetJsonbP(
            DirectFunctionCall2(jsonb_delete, JsonbPGetDatum(result), CStringGetTextDatum("text")));
    } else {
        values[1] = (Datum)0;
    }

    if (VARSIZE(result) > 64 * 1024 + (file ? (size_t)file->val.string.len : 0))
        bo_fail(503, "response_too_large", NULL);
    values[0] = JsonbPGetDatum(result);
    PG_RETURN_DATUM(HeapTupleGetDatum(heap_form_tuple(descriptor, values, nulls)));
}
