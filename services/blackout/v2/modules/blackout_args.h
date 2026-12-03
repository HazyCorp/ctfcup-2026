#ifndef BLACKOUT_ARGS_H
#define BLACKOUT_ARGS_H
#include <cJSON.h>
#include <stddef.h>

int blackout_args(cJSON *object, const char *args, size_t len);

#endif
