#include <ngx_http.h>
#include <cJSON.h>
#include "blackout_db.h"

typedef struct {
    ngx_str_t dsn;
    ngx_thread_pool_t *pool;
    ngx_array_t *public_keys;
} blackout_conf;

typedef struct {
    time_t expires;
    ngx_str_t json;
} blackout_jwk;

typedef struct {
    ngx_http_request_t *request;
    const char *dsn;
    char *input, *output, *body_json;
    cJSON *request_json;
    ngx_chain_t *body;
    int failed;
    int committed, awaiting_flush;
    blackout_wal wal;
    uint64_t generation, after_probe;
    ngx_msec_t flush_deadline;
    char sqlstate[6];
} blackout_task;

static ngx_int_t blackout_handler(ngx_http_request_t *r);
static void blackout_body(ngx_http_request_t *r);
static ngx_int_t blackout_jwks(ngx_http_request_t *r);

static void *blackout_create(ngx_conf_t *cf)
{
    return ngx_pcalloc(cf->pool, sizeof(blackout_conf));
}

static char *blackout_merge(ngx_conf_t *cf, void *parent, void *child)
{
    blackout_conf *p = parent, *c = child;
    ngx_conf_merge_str_value(c->dsn, p->dsn, "");

    if (!c->pool)
        c->pool = p->pool;

    return NGX_CONF_OK;
}

static char *blackout_enable(ngx_conf_t *cf, ngx_command_t *cmd, void *conf)
{
    blackout_conf *c = conf;
    ngx_http_core_loc_conf_t *core = ngx_http_conf_get_module_loc_conf(cf, ngx_http_core_module);
    ngx_str_t name = ngx_string("blackout");
    ngx_str_t *args = cf->args->elts;
    (void)cmd;

    if (cf->args->nelts == 2)
        name = args[1];

    c->pool = ngx_thread_pool_add(cf, &name);
    if (!c->pool)
        return NGX_CONF_ERROR;

    core->handler = blackout_handler;

    return NGX_CONF_OK;
}

static char *blackout_add_jwk(ngx_conf_t *cf, ngx_command_t *cmd, void *conf)
{
    blackout_conf *c = conf;
    ngx_http_core_loc_conf_t *core = ngx_http_conf_get_module_loc_conf(cf, ngx_http_core_module);
    ngx_str_t *args = cf->args->elts;
    blackout_jwk *key;
    (void)cmd;

    if (c->public_keys == NULL) {
        c->public_keys = ngx_array_create(cf->pool, 2, sizeof(blackout_jwk));
        if (c->public_keys == NULL)
            return NGX_CONF_ERROR;
    }

    key = ngx_array_push(c->public_keys);
    if (key == NULL)
        return NGX_CONF_ERROR;
    key->expires = ngx_atotm(args[1].data, args[1].len);
    if (key->expires == (time_t) NGX_ERROR ||
        (key->expires == 0) != (c->public_keys->nelts == 1))
        return "requires the current key first, followed by keys with expiry times";
    key->json.data = ngx_pnalloc(cf->pool, ngx_base64_decoded_length(args[2].len));
    if (key->json.data == NULL || ngx_decode_base64(&key->json, &args[2]) != NGX_OK)
        return NGX_CONF_ERROR;
    core->handler = blackout_jwks;
    return NGX_CONF_OK;
}

static ngx_command_t blackout_commands[] = {
    {ngx_string("blackout"), NGX_HTTP_LOC_CONF | NGX_CONF_NOARGS | NGX_CONF_TAKE1, blackout_enable,
     NGX_HTTP_LOC_CONF_OFFSET, 0, NULL},
    {ngx_string("blackout_database"),
     NGX_HTTP_MAIN_CONF | NGX_HTTP_SRV_CONF | NGX_HTTP_LOC_CONF | NGX_CONF_TAKE1,
     ngx_conf_set_str_slot, NGX_HTTP_LOC_CONF_OFFSET, offsetof(blackout_conf, dsn), NULL},
    {ngx_string("blackout_jwk"), NGX_HTTP_LOC_CONF | NGX_CONF_TAKE2, blackout_add_jwk,
     NGX_HTTP_LOC_CONF_OFFSET, 0, NULL},
    ngx_null_command};
static ngx_http_module_t blackout_context = {
    NULL, NULL, NULL, NULL, NULL, NULL, blackout_create, blackout_merge};
ngx_module_t ngx_http_blackout_module = {NGX_MODULE_V1,
                                         &blackout_context,
                                         blackout_commands,
                                         NGX_HTTP_MODULE,
                                         NULL,
                                         NULL,
                                         NULL,
                                         NULL,
                                         NULL,
                                         NULL,
                                         NULL,
                                         NGX_MODULE_V1_PADDING};

static ngx_int_t blackout_jwks(ngx_http_request_t *r)
{
    static const char prefix[] = "{\"keys\":[";
    ngx_str_t type = ngx_string("application/json");
    ngx_http_complex_value_t response = {0};
    blackout_conf *c = ngx_http_get_module_loc_conf(r, ngx_http_blackout_module);
    blackout_jwk *keys = c->public_keys->elts;
    time_t now = ngx_time();
    size_t capacity = sizeof(prefix) - 1 + 2;
    u_char *dst;
    ngx_uint_t i;

    if (!(r->method & (NGX_HTTP_GET | NGX_HTTP_HEAD)))
        return NGX_HTTP_NOT_ALLOWED;
    for (i = 0; i < c->public_keys->nelts; i++)
        capacity += keys[i].json.len + 1;
    response.value.data = ngx_pnalloc(r->pool, capacity);
    if (response.value.data == NULL)
        return NGX_HTTP_INTERNAL_SERVER_ERROR;
    dst = ngx_cpymem(response.value.data, prefix, sizeof(prefix) - 1);
    for (i = 0; i < c->public_keys->nelts; i++) {
        if (keys[i].expires && keys[i].expires <= now)
            continue;
        if (i != 0)
            *dst++ = ',';
        dst = ngx_cpymem(dst, keys[i].json.data, keys[i].json.len);
    }
    dst = ngx_cpymem(dst, "]}", 2);
    response.value.len = dst - response.value.data;
    return ngx_http_send_response(r, NGX_HTTP_OK, &type, &response);
}

static int add_string(cJSON *object, const char *key, const u_char *data, size_t len)
{
    char *s;
    int ok;

    if (memchr(data, 0, len))
        return 0;

    s = malloc(len + 1);
    if (!s)
        return 0;

    memcpy(s, data, len);
    s[len] = 0;
    ok = cJSON_AddStringToObject(object, key, s) != NULL;
    free(s);

    return ok;
}

static int parse_args(cJSON *object, const char *args, size_t len)
{
    size_t start = 0, end, split, i;
    u_char *key, *val, *src, *dst;
    while (start < len) {
        for (end = start; end < len && args[end] != '&'; end++) {
        }

        for (split = start; split < end && args[split] != '='; split++) {
        }

        key = (u_char *)strndup(args + start, split - start);
        val = (u_char *)strndup(args + (split < end ? split + 1 : end),
                                split < end ? end - split - 1 : 0);
        if (!key || !val) {
            free(key);
            free(val);

            return 0;
        }

        for (i = 0; key[i]; i++)
            if (key[i] == '+')
                key[i] = ' ';
        for (i = 0; val[i]; i++)
            if (val[i] == '+')
                val[i] = ' ';
        src = key;
        dst = key;
        ngx_unescape_uri(&dst, &src, strlen((char *)key), 0);
        *dst = 0;
        src = val;
        dst = val;
        ngx_unescape_uri(&dst, &src, strlen((char *)val), 0);
        *dst = 0;
        if (cJSON_HasObjectItem(object, (char *)key)) {
            free(key);
            free(val);

            return 0;
        }

        cJSON_AddStringToObject(object, (char *)key, (char *)val);
        free(key);
        free(val);
        start = end + 1;
    }

    return 1;
}

static void blackout_work(void *data, ngx_log_t *log)
{
    blackout_task *t = data;
    ngx_chain_t *cl;
    size_t size = 0, offset = 0, n;
    unsigned char *raw = NULL;
    ngx_str_t src, encoded;
    cJSON *input = t->request_json, *parsed = NULL, *headers, *type, *path;
    PGresult *result = NULL;
    const char *state, *params[2] = {NULL, NULL};
    (void)log;
    t->request_json = NULL;
    if (!input)
        goto fail;

    for (cl = t->body; cl; cl = cl->next)
        size += (size_t)ngx_buf_size(cl->buf);
    if (size > 20971520)
        goto fail;

    raw = malloc(size + 1);
    if (!raw)
        goto fail;

    for (cl = t->body; cl; cl = cl->next) {
        n = (size_t)ngx_buf_size(cl->buf);

        /* nginx emits a zero-size terminal buffer for Content-Length: 0. */
        if (n == 0)
            continue;
        if (ngx_buf_in_memory(cl->buf))
            memcpy(raw + offset, cl->buf->pos, n);
        else if (!cl->buf->file ||
                 pread(cl->buf->file->fd, raw + offset, n, cl->buf->file_pos) != (ssize_t)n)
            goto fail;

        offset += n;
    }

    raw[size] = 0;
    headers = cJSON_GetObjectItemCaseSensitive(input, "headers");
    type = cJSON_GetObjectItemCaseSensitive(headers, "content-type");
    path = cJSON_GetObjectItemCaseSensitive(input, "path");
    if (path && !strcmp(path->valuestring, "/api/files")) {
        src.data = raw;
        src.len = size;
        encoded.len = ngx_base64_encoded_length(size);
        encoded.data = malloc(encoded.len + 1);
        if (!encoded.data)
            goto fail;

        ngx_encode_base64(&encoded, &src);
        encoded.data[encoded.len] = 0;
        cJSON_AddStringToObject(input, "file_base64", (char *)encoded.data);
        free(encoded.data);
    } else if (size && type &&
               !strncmp(type->valuestring, "application/x-www-form-urlencoded", 33)) {
        parsed = cJSON_CreateObject();
        if (!parse_args(parsed, (char *)raw, size))
            goto bad_json;

        cJSON_AddItemToObject(input, "body", parsed);
        parsed = NULL;
    } else if (size) {
        const char *end = NULL;

        if (size > 1048576) {
            t->output =
                strdup("{\"status\":413,\"body\":{\"error\":{\"code\":\"request_too_large\"}}}");
            goto done;
        }

        if (memchr(raw, '\0', size))
            goto bad_json;

        parsed = cJSON_ParseWithLengthOpts((char *)raw, size + 1, &end, 1);
        if (!cJSON_IsObject(parsed) || end != (char *)raw + size)
            goto bad_json;

        /* PostgreSQL parses the original number tokens without a double round trip. */
        params[1] = (char *)raw;
        cJSON_Delete(parsed);
        parsed = NULL;
    }

    t->input = cJSON_PrintUnformatted(input);
    if (!t->input)
        goto fail;

    params[0] = t->input;
    result = blackout_query(t->dsn,
                            "CALL portal.http(CASE WHEN $2::jsonb IS NULL THEN $1::jsonb "
                            "ELSE jsonb_set($1::jsonb, '{body}', $2::jsonb) END, NULL, NULL)",
                            2, params);
    if (!result || PQresultStatus(result) != PGRES_TUPLES_OK || PQntuples(result) != 1) {
        t->output = blackout_error_response(result);
        if (t->output)
            goto done;
        state = result ? PQresultErrorField(result, PG_DIAG_SQLSTATE) : NULL;
        if (state)
            memcpy(t->sqlstate, state, 5);
        goto fail;
    }

    if (!blackout_wal_read(&t->wal))
        goto fail;
    t->committed = 1;
    t->output = strdup(PQgetvalue(result, 0, 0));
    if (!t->output)
        goto fail;
    if (!PQgetisnull(result, 0, 1)) {
        t->body_json = strdup(PQgetvalue(result, 0, 1));
        if (!t->body_json || (path && !strcmp(path->valuestring, "/oauth2/token") &&
                              !blackout_sign_response(&t->body_json)))
            goto fail;
    }

    goto done;

bad_json:
    t->output = strdup("{\"status\":400,\"body\":{\"error\":{\"code\":\"invalid_json\",\"message\":"
                       "\"Invalid request body\"}}}");
    goto done;

fail:
    t->failed = 1;

done:
    PQclear(result);
    free(raw);
    free(t->input);
    t->input = NULL;
    cJSON_Delete(parsed);
    cJSON_Delete(input);
}

static ngx_int_t set_header(ngx_http_request_t *r, const char *key, const char *value)
{
    ngx_table_elt_t *h;
    size_t len = strlen(value);

    if (strchr(value, '\r') || strchr(value, '\n'))
        return NGX_ERROR;

    h = ngx_list_push(&r->headers_out.headers);
    if (!h)
        return NGX_ERROR;

    h->hash = 1;
    h->key.len = strlen(key);
    h->key.data = (u_char *)key;
    h->value.len = len;
    h->value.data = ngx_pnalloc(r->pool, len);
    if (!h->value.data)
        return NGX_ERROR;

    memcpy(h->value.data, value, len);

    return NGX_OK;
}

static void blackout_complete(ngx_event_t *event)
{
    blackout_task *t = event->data;
    ngx_http_request_t *r = t->request;
    cJSON *out = NULL, *value, *body;
    char *text = NULL;
    ngx_str_t src, decoded;
    ngx_buf_t *buffer;
    ngx_chain_t chain;
    ngx_int_t rc = NGX_HTTP_SERVICE_UNAVAILABLE;
    const char *names[][2] = {{"cookie", "Set-Cookie"},
                              {"location", "Location"},
                              {"sha256", "X-Content-SHA256"},
                              {"disposition", "Content-Disposition"}};
    size_t i, len;

    if (event->timedout && !t->awaiting_flush) {
        event->timedout = 0;
        ngx_log_error(NGX_LOG_WARN, r->connection->log, 0,
                      "blackout database task is still running");
        ngx_add_timer(event, 10000);
        return;
    }

    if (event->timer_set)
        ngx_del_timer(event);
    event->timedout = 0;

    if (t->committed && !t->failed && !r->done && !r->main->terminated) {
        int ready;
        if (!t->awaiting_flush) {
            t->flush_deadline = ngx_current_msec + 5000;
            t->after_probe = blackout_wal_last_probe();
        }
        ready = blackout_wal_ready(t->generation, &t->wal, t->after_probe);
        if (ready == 0 && (ngx_msec_int_t)(t->flush_deadline - ngx_current_msec) > 0) {
            t->awaiting_flush = 1;
            ngx_add_timer(event, 1);
            return;
        }
        if (ready != 1) {
            t->failed = 1;
            memcpy(t->sqlstate, "08006", 6);
        }
    }

    blackout_wal_release();
    r->main->blocked--;
    r->aio = 0;
    if (r->done || r->main->terminated) {

        /* A disconnected client must not free a pool still used by a DB task. */
        free(t->output);
        free(t->body_json);
        r->connection->write->handler(r->connection->write);
        return;
    }

    if (t->failed || !(out = cJSON_Parse(t->output))) {
        ngx_log_error(NGX_LOG_ERR, r->connection->log, 0,
                      "blackout database request failed (SQLSTATE %s)", t->sqlstate);
        goto done;
    }

    value = cJSON_GetObjectItemCaseSensitive(out, "status");
    r->headers_out.status = cJSON_IsNumber(value) ? (ngx_uint_t)value->valueint : 200;
    for (i = 0; i < sizeof(names) / sizeof(names[0]); i++) {
        value = cJSON_GetObjectItemCaseSensitive(out, names[i][0]);
        if (cJSON_IsString(value) && set_header(r, names[i][1], value->valuestring) != NGX_OK)
            goto done;
    }

    value = cJSON_GetObjectItemCaseSensitive(out, "type");
    text = strdup(cJSON_IsString(value) ? value->valuestring : "application/json; charset=utf-8");
    if (!text)
        goto done;

    len = strlen(text);
    r->headers_out.content_type.len = len;
    r->headers_out.content_type.data = ngx_pnalloc(r->pool, len);
    if (!r->headers_out.content_type.data)
        goto done;

    memcpy(r->headers_out.content_type.data, text, len);
    free(text);
    text = NULL;
    body = cJSON_GetObjectItemCaseSensitive(out, "body");
    value = cJSON_GetObjectItemCaseSensitive(out, "base64");
    if (cJSON_IsString(value)) {
        src.data = (u_char *)value->valuestring;
        src.len = strlen(value->valuestring);
        decoded.len = ngx_base64_decoded_length(src.len);
        decoded.data = ngx_pnalloc(r->pool, decoded.len + 1);
        if (!decoded.data || ngx_decode_base64(&decoded, &src) != NGX_OK)
            goto done;
    } else {
        value = cJSON_GetObjectItemCaseSensitive(out, "text");
        if (t->body_json) {
            text = t->body_json;
            t->body_json = NULL;
        } else {
            text = cJSON_IsString(value) ? strdup(value->valuestring)
                                         : (body ? cJSON_PrintUnformatted(body) : strdup("{}"));
        }
        if (!text)
            goto done;

        decoded.len = strlen(text);
        decoded.data = ngx_pnalloc(r->pool, decoded.len + 1);
        if (!decoded.data)
            goto done;

        memcpy(decoded.data, text, decoded.len);
    }

    r->headers_out.content_length_n = (off_t)decoded.len;
    rc = ngx_http_send_header(r);
    if (rc == NGX_ERROR || rc > NGX_OK || r->header_only)
        goto done;

    buffer = ngx_calloc_buf(r->pool);
    if (!buffer) {
        rc = NGX_HTTP_INTERNAL_SERVER_ERROR;
        goto done;
    }

    buffer->pos = decoded.data;
    buffer->last = decoded.data + decoded.len;
    buffer->memory = 1;
    buffer->last_buf = 1;
    chain.buf = buffer;
    chain.next = NULL;
    rc = ngx_http_output_filter(r, &chain);

done:
    free(text);
    free(t->output);
    free(t->body_json);
    cJSON_Delete(out);
    ngx_http_finalize_request(r, rc);
}

/* Only these headers are part of the SQL API. nginx still validates the full
 * HTTP message; transport headers need not be allocated, encoded and parsed
 * again for every database call. Keep every application/authentication field. */
static const char *application_header(const ngx_table_elt_t *header)
{
    static const char *names[] = {"authorization", "content-type", "cookie", "origin",
                                  "x-csrf-token", "x-organization-id", "x-file-name", "x-upload-id"};
    size_t i;
    for (i = 0; i < sizeof(names) / sizeof(names[0]); i++)
        if (header->key.len == strlen(names[i]) &&
            ngx_strncasecmp(header->key.data, (u_char *)names[i], header->key.len) == 0)
            return names[i];
    return NULL;
}

static void blackout_body(ngx_http_request_t *r)
{
    blackout_conf *conf = ngx_http_get_module_loc_conf(r, ngx_http_blackout_module);
    ngx_thread_task_t *task = ngx_thread_task_alloc(r->pool, sizeof(blackout_task));
    blackout_task *t;
    ngx_list_part_t *part;
    ngx_table_elt_t *h;
    ngx_uint_t i;
    const char *key;
    cJSON *input = cJSON_CreateObject(), *headers = cJSON_CreateObject(),
          *query = cJSON_CreateObject();
    if (!task || !input || !headers || !query)
        goto fail;

    cJSON_AddItemToObject(input, "headers", headers);
    headers = NULL;
    cJSON_AddItemToObject(input, "query", query);
    query = NULL;
    if (!add_string(input, "method", r->method_name.data, r->method_name.len) ||
        !add_string(input, "path", r->uri.data, r->uri.len) ||
        !parse_args(cJSON_GetObjectItemCaseSensitive(input, "query"), (char *)r->args.data,
                    r->args.len))
        goto fail;

    for (part = &r->headers_in.headers.part; part; part = part->next) {
        h = part->elts;
        for (i = 0; i < part->nelts; i++) {
            key = application_header(&h[i]);
            if (key && !add_string(cJSON_GetObjectItemCaseSensitive(input, "headers"), key,
                                   h[i].value.data, h[i].value.len))
                goto fail;
        }
    }

    t = task->ctx;
    t->request = r;
    t->dsn = (char *)conf->dsn.data;
    t->body = r->request_body ? r->request_body->bufs : NULL;
    t->request_json = input;
    task->handler = blackout_work;
    task->event.handler = blackout_complete;
    task->event.data = t;
    t->generation = blackout_wal_acquire();
    if (ngx_thread_task_post(conf->pool, task) != NGX_OK) {
        blackout_wal_release();
        t->request_json = NULL;
        goto fail;
    }

    r->main->blocked++;
    r->aio = 1;

    /* Non-cancelable timer keeps a gracefully exiting worker alive for SQL. */
    ngx_add_timer(&task->event, 10000);
    /* The posted task exclusively owns the JSON tree from this point. */
    return;

fail:
    cJSON_Delete(input);
    cJSON_Delete(headers);
    cJSON_Delete(query);
    ngx_http_finalize_request(r, NGX_HTTP_SERVICE_UNAVAILABLE);
}

static ngx_int_t blackout_handler(ngx_http_request_t *r)
{
    ngx_int_t rc = ngx_http_read_client_request_body(r, blackout_body);

    return rc >= NGX_HTTP_SPECIAL_RESPONSE ? rc : NGX_DONE;
}
