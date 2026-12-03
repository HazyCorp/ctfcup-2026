#include "blackout_args.h"
#include <stdlib.h>
#include <string.h>

static int hex(unsigned char ch)
{
    if (ch >= '0' && ch <= '9')
        return ch - '0';
    ch |= 32;
    return ch >= 'a' && ch <= 'f' ? ch - 'a' + 10 : -1;
}

/* Decode in place. Reject ambiguous C strings and non-scalar UTF-8 before
 * inserting keys into cJSON or handing strings to PostgreSQL. */
static int decode(char *part, char *end)
{
    unsigned char *dst = (unsigned char *)part, *start = dst;
    while (part < end) {
        unsigned char ch = *part++;
        if (ch == '%') {
            int high, low;
            if (end - part < 2 || (high = hex(part[0])) < 0 || (low = hex(part[1])) < 0)
                return 0;
            ch = (unsigned char)(high * 16 + low);
            part += 2;
        } else if (ch == '+') {
            ch = ' ';
        }
        if (!ch)
            return 0;
        *dst++ = ch;
    }
    *dst = '\0';
    while (start < dst) {
        unsigned char ch = *start++;
        size_t extra, i;
        if (ch < 0x80)
            continue;
        if (ch < 0xc2 || ch > 0xf4)
            return 0;
        extra = ch < 0xe0 ? 1 : (ch < 0xf0 ? 2 : 3);
        if ((size_t)(dst - start) < extra ||
            (ch == 0xe0 && *start < 0xa0) || (ch == 0xed && *start >= 0xa0) ||
            (ch == 0xf0 && *start < 0x90) || (ch == 0xf4 && *start >= 0x90))
            return 0;
        for (i = 0; i < extra; i++)
            if ((*start++ & 0xc0) != 0x80)
                return 0;
    }
    return 1;
}

int blackout_args(cJSON *object, const char *args, size_t len)
{
    char *copy, *key, *end, *split, *value, *limit;
    size_t i, pairs = 1;
    int ok = 0;

    if (!len)
        return 1;
    for (i = 0; i < len; i++)
        if (args[i] == '&' && ++pairs > 128)
            return 0;
    copy = malloc(len + 1);
    if (!copy)
        return 0;
    memcpy(copy, args, len);
    limit = copy + len;
    *limit = '\0';
    key = copy;
    while (key < limit) {
        end = memchr(key, '&', limit - key);
        if (!end)
            end = limit;
        split = memchr(key, '=', end - key);
        value = split ? split + 1 : end;
        if (!decode(key, split ? split : end) || !decode(value, end) ||
            cJSON_HasObjectItem(object, key) || !cJSON_AddStringToObject(object, key, value))
            goto done;
        if (end == limit)
            break;
        key = end + 1;
    }
    ok = 1;
done:
    free(copy);
    return ok;
}
