#include "blackout_native.h"

static emit_log_hook_type previous_log_hook;

static void application_log(ErrorData *error)
{
    if (previous_log_hook)
        previous_log_hook(error);

    /* Domain failures are normal HTTP 4xx/5xx responses, already returned over
     * libpq. Preserve database warnings, unexpected errors and crash reports. */
    if (error->elevel == ERROR && error->sqlerrcode == ERRCODE_RAISE_EXCEPTION && error->detail)
        error->output_to_server = false;
}

void blackout_log_init(void)
{
    previous_log_hook = emit_log_hook;
    emit_log_hook = application_log;
}
