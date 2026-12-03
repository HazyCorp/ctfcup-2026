#include "blackout_native.h"
#include "miscadmin.h"
#include "libpq/libpq-be.h"

static emit_log_hook_type previous_log_hook;

static bool expected_api_error(ErrorData *error)
{
    const char *status;
    /* Compare the authenticated connection role even inside SECURITY DEFINER
     * routines. Error reporting must not perform catalog lookups. */
    if (error->elevel != ERROR || !MyProcPort || !MyProcPort->user_name ||
        strcmp(MyProcPort->user_name, "blackout_api") != 0)
        return false;

    /* Match the client data and constraint errors mapped by blackout_errors.c.
     * Lock failures, unexpected SQLSTATEs, warnings and crashes remain visible. */
    switch (error->sqlerrcode) {
    case ERRCODE_UNIQUE_VIOLATION:
    case ERRCODE_INVALID_TEXT_REPRESENTATION:
    case ERRCODE_INVALID_DATETIME_FORMAT:
    case ERRCODE_DATETIME_FIELD_OVERFLOW:
    case ERRCODE_NUMERIC_VALUE_OUT_OF_RANGE:
    case ERRCODE_CHECK_VIOLATION:
    case ERRCODE_NOT_NULL_VIOLATION:
    case ERRCODE_FOREIGN_KEY_VIOLATION:
    case ERRCODE_INVALID_PARAMETER_VALUE:
    case ERRCODE_CHARACTER_NOT_IN_REPERTOIRE:
    case ERRCODE_UNTRANSLATABLE_CHARACTER:
        return true;
    case ERRCODE_RAISE_EXCEPTION:
        /* bo_fail and portal.fail emit the two fixed domain envelope formats. */
        if (!error->detail)
            return false;
        if (!strncmp(error->detail, "{\"status\":", sizeof("{\"status\":") - 1))
            return error->detail[sizeof("{\"status\":") - 1] == '4';
        if (strncmp(error->detail, "{\"body\": {\"error\":", sizeof("{\"body\": {\"error\":") - 1))
            return false;
        status = strstr(error->detail, "}, \"status\": ");
        return status && status[sizeof("}, \"status\": ") - 1] == '4';
    default:
        return false;
    }
}

static void application_log(ErrorData *error)
{
    if (expected_api_error(error))
        error->output_to_server = false;
    if (previous_log_hook)
        previous_log_hook(error);
}

void blackout_log_init(void)
{
    previous_log_hook = emit_log_hook;
    emit_log_hook = application_log;
}
