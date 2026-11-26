#include "blackout_db.h"
#include <cJSON.h>

/* PostgreSQL has already rolled back the implicit request transaction before
 * returning ErrorResponse. Map expected failures here instead of opening an
 * extra SQL exception subtransaction around every successful HTTP request. */
char *blackout_error_response(PGresult *result)
{
    const char *state = result ? PQresultErrorField(result, PG_DIAG_SQLSTATE) : NULL;
    const char *code, *message;
    int status;
    cJSON *out, *body, *error;
    char *encoded;
    if (!state)
        return NULL;
    if (!strcmp(state, "P0001")) {
        const char *detail = PQresultErrorField(result, PG_DIAG_MESSAGE_DETAIL);
        cJSON *number;
        out = detail ? cJSON_Parse(detail) : NULL;
        number = cJSON_GetObjectItemCaseSensitive(out, "status");
        body = cJSON_GetObjectItemCaseSensitive(out, "body");
        if (!cJSON_IsNumber(number) || number->valuedouble < 400 || number->valuedouble > 599 ||
            !cJSON_IsObject(body)) {
            cJSON_Delete(out);
            return NULL;
        }
        encoded = cJSON_PrintUnformatted(out);
        cJSON_Delete(out);
        return encoded;
    }
    if (!strcmp(state, "23505")) {
        status = 409;
        code = "conflict";
        message = "Запись уже существует";
    } else if (!strcmp(state, "22P02") || !strcmp(state, "22007") || !strcmp(state, "22008") ||
               !strcmp(state, "22003") || !strcmp(state, "23514") || !strcmp(state, "23502") ||
               !strcmp(state, "23503") || !strcmp(state, "22023") || !strcmp(state, "22021") ||
               !strcmp(state, "22P05")) {
        status = 400;
        code = "invalid_input";
        message = "Некорректный запрос";
    } else if (!strcmp(state, "40001") || !strcmp(state, "40P01") || !strcmp(state, "55P03")) {
        status = 409;
        code = "retry";
        message = "Повторите запрос";
    } else {
        return NULL;
    }
    out = cJSON_CreateObject();
    body = cJSON_AddObjectToObject(out, "body");
    error = cJSON_AddObjectToObject(body, "error");
    cJSON_AddNumberToObject(out, "status", status);
    cJSON_AddStringToObject(error, "code", code);
    cJSON_AddStringToObject(error, "message", message);
    encoded = cJSON_PrintUnformatted(out);
    cJSON_Delete(out);
    return encoded;
}
