#include <ngx_http.h>
#include <cJSON.h>
#include <stdatomic.h>
#include <poll.h>

#define BODY_LIMIT (1024 * 1024)
#define FILE_LIMIT (20 * 1024 * 1024)
#define RESPONSE_LIMIT (4 * 1024 * 1024)
#define INPUT_BUDGET (48 * 1024 * 1024)
#define OUTPUT_BUDGET (56 * 1024 * 1024)
#define QUEUE_TIMEOUT 5000
#include "blackout_db.h"
#include "blackout_args.h"

/* Queue membership, reservations and lane counters belong to the event loop. */
typedef struct {
    ngx_thread_pool_t *pool;
    ngx_queue_t queue;
    ngx_uint_t running, capacity;
} blackout_lane;

static size_t input_reserved, output_reserved;

typedef struct {
    ngx_str_t dsn;
    blackout_lane *lane;
    ngx_array_t *public_keys;
} blackout_conf;

typedef struct {
    time_t expires;
    ngx_str_t json;
} blackout_jwk;

typedef struct {
    ngx_http_request_t *request;
    const char *dsn;
    blackout_lane *lane;
    ngx_thread_task_t *task;
    ngx_queue_t queue;
    ngx_event_t queue_timer;
    size_t body_size, received, input_charge, output_charge, payload_size;
    int upload, download, queued, slot, expired, client_fd;
    _Atomic int cancelled;
    uint64_t deadline;
    u_char *payload;
    cJSON *response;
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

    if (!c->lane)
        c->lane = p->lane;

    return NGX_CONF_OK;
}

extern ngx_module_t ngx_http_blackout_module;

static ngx_http_request_body_filter_pt next_body_filter;

/* Core limits fixed-length requests before this handler and ordinary chunked
 * requests as they arrive. The /api/files location also serves non-POST methods,
 * so apply the method-specific bound to each incoming chunk there as well. */
static ngx_int_t blackout_body_filter(ngx_http_request_t *r, ngx_chain_t *in)
{
    blackout_task *t = ngx_http_get_module_ctx(r, ngx_http_blackout_module);
    ngx_chain_t *cl;
    if (t && !t->upload && r->headers_in.chunked) {
        for (cl = in; cl; cl = cl->next) {
            off_t size = ngx_buf_size(cl->buf);
            if (size < 0 || (uint64_t)size > BODY_LIMIT - t->received)
                return NGX_HTTP_REQUEST_ENTITY_TOO_LARGE;
            t->received += size;
        }
    }
    return next_body_filter(r, in);
}

static ngx_int_t blackout_init_filter(ngx_conf_t *cf)
{
    (void)cf;
    next_body_filter = ngx_http_top_request_body_filter;
    ngx_http_top_request_body_filter = blackout_body_filter;
    return NGX_OK;
}

static void *blackout_lanes(ngx_conf_t *cf)
{
    return ngx_array_create(cf->pool, 3, sizeof(blackout_lane *));
}

static char *blackout_enable(ngx_conf_t *cf, ngx_command_t *cmd, void *conf)
{
    blackout_conf *c = conf;
    ngx_http_core_loc_conf_t *core = ngx_http_conf_get_module_loc_conf(cf, ngx_http_core_module);
    ngx_array_t *lanes = ngx_http_conf_get_module_main_conf(cf, ngx_http_blackout_module);
    ngx_str_t *args = cf->args->elts;
    ngx_thread_pool_t *pool = ngx_thread_pool_add(cf, &args[1]);
    ngx_int_t capacity = ngx_atoi(args[2].data, args[2].len);
    blackout_lane **entries = lanes->elts, **entry;
    ngx_uint_t i;
    (void)cmd;

    if (!pool || capacity < 1 || capacity > 32)
        return NGX_CONF_ERROR;
    for (i = 0; i < lanes->nelts; i++) {
        if (entries[i]->pool == pool) {
            if (entries[i]->capacity != (ngx_uint_t)capacity)
                return "requires one concurrency limit per thread pool";
            c->lane = entries[i];
            break;
        }
    }
    if (!c->lane) {
        entry = ngx_array_push(lanes);
        c->lane = ngx_pcalloc(cf->pool, sizeof(blackout_lane));
        if (!entry || !c->lane)
            return NGX_CONF_ERROR;
        *entry = c->lane;
        c->lane->pool = pool;
        c->lane->capacity = (ngx_uint_t)capacity;
        ngx_queue_init(&c->lane->queue);
    }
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
    {ngx_string("blackout"), NGX_HTTP_LOC_CONF | NGX_CONF_TAKE2, blackout_enable,
     NGX_HTTP_LOC_CONF_OFFSET, 0, NULL},
    {ngx_string("blackout_database"),
     NGX_HTTP_MAIN_CONF | NGX_HTTP_SRV_CONF | NGX_HTTP_LOC_CONF | NGX_CONF_TAKE1,
     ngx_conf_set_str_slot, NGX_HTTP_LOC_CONF_OFFSET, offsetof(blackout_conf, dsn), NULL},
    {ngx_string("blackout_jwk"), NGX_HTTP_LOC_CONF | NGX_CONF_TAKE2, blackout_add_jwk,
     NGX_HTTP_LOC_CONF_OFFSET, 0, NULL},
    ngx_null_command};
static ngx_http_module_t blackout_context = {
    NULL, blackout_init_filter, blackout_lanes, NULL, NULL, NULL, blackout_create, blackout_merge};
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

static uint64_t monotonic_ms(void)
{
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    return (uint64_t)now.tv_sec * 1000 + now.tv_nsec / 1000000;
}

/* Called by libpq's wrapper immediately before dispatch, including after a
 * reconnect or prepare. A submitted command is never cancelled or replayed. */
static int request_current(void *data)
{
    blackout_task *t = data;
    struct pollfd peer = {t->client_fd, POLLRDHUP, 0};
    if (atomic_load(&t->cancelled) || monotonic_ms() >= t->deadline ||
        (poll(&peer, 1, 0) > 0 && (peer.revents & (POLLRDHUP | POLLHUP | POLLERR | POLLNVAL)))) {
        t->expired = 1;
        return 0;
    }
    return 1;
}

static unsigned char *read_body(blackout_task *t)
{
    ngx_chain_t *cl;
    unsigned char *raw = malloc(t->body_size + 1);
    size_t n, offset = 0;
    if (!raw)
        return NULL;
    for (cl = t->body; cl; cl = cl->next) {
        n = (size_t)ngx_buf_size(cl->buf);
        if (!n)
            continue;
        if (ngx_buf_in_memory(cl->buf)) {
            memcpy(raw + offset, cl->buf->pos, n);
        } else if (!cl->buf->file ||
                   pread(cl->buf->file->fd, raw + offset, n, cl->buf->file_pos) != (ssize_t)n) {
            free(raw);
            return NULL;
        }
        offset += n;
    }
    raw[offset] = 0;
    return raw;
}

static int render(blackout_task *t, const char *metadata, const char *json, int sign)
{
    cJSON *body, *plain, *file;
    ngx_str_t src, dst;
    char *text;
    size_t len;

    t->response = cJSON_Parse(metadata);
    if (!t->response)
        return 0;
    file = cJSON_GetObjectItemCaseSensitive(t->response, "base64");
    if (cJSON_IsString(file)) {
        src.data = (u_char *)file->valuestring;
        src.len = strlen(file->valuestring);
        if (!t->download || src.len % 4 || src.len > ngx_base64_encoded_length(FILE_LIMIT))
            return 0;
        /* Decode off the event loop. The destination has exact file size
         * (including legitimate empty files) and survives slow socket writes. */
        len = ngx_base64_decoded_length(src.len);
        if (src.len && src.data[src.len - 1] == '=') {
            len--;
            if (src.data[src.len - 2] == '=')
                len--;
        }
        dst.data = malloc(len + 1);
        if (!dst.data)
            return 0;
        t->payload = dst.data;
        if (ngx_decode_base64(&dst, &src) != NGX_OK || dst.len != len)
            return 0;
        t->payload_size = dst.len;
        cJSON_DeleteItemFromObjectCaseSensitive(t->response, "base64");
    } else {
        body = cJSON_GetObjectItemCaseSensitive(t->response, "body");
        plain = cJSON_GetObjectItemCaseSensitive(t->response, "text");
        if (json)
            text = strdup(json);
        else if (cJSON_IsString(plain))
            text = strdup(plain->valuestring);
        else
            text = body ? cJSON_PrintUnformatted(body) : strdup("{}");
        if (!text)
            return 0;
        if (sign && !blackout_sign_response(&text)) {
            free(text);
            return 0;
        }
        t->payload = (u_char *)text;
        t->payload_size = strlen(text);
        cJSON_DeleteItemFromObjectCaseSensitive(t->response, "body");
        cJSON_DeleteItemFromObjectCaseSensitive(t->response, "text");
    }
    return t->payload_size <= t->output_charge;
}

static int form_type(const char *s)
{
    static const char type[] = "application/x-www-form-urlencoded";
    size_t n = sizeof(type) - 1;
    return !strncasecmp(s, type, n) &&
           (s[n] == 0 || s[n] == ';' || s[n] == ' ' || s[n] == '\t');
}

static void blackout_work(void *data, ngx_log_t *log)
{
    static const char normal[] =
        "CALL portal.http(CASE WHEN $2::jsonb IS NULL THEN $1::jsonb "
        "ELSE jsonb_set($1::jsonb, '{body}', $2::jsonb) END, NULL, NULL)";
    static const char preflight[] =
        "CALL portal.http(jsonb_set($1::jsonb,'{method}','\"CHECK_UPLOAD\"'), NULL, NULL)";
    static const char upload[] =
        "CALL portal.http(jsonb_set($1::jsonb,'{file_base64}',to_jsonb(encode($2::bytea,'base64'))), NULL, NULL)";
    blackout_task *t = data;
    cJSON *input = t->request_json, *form, *headers, *type, *path, *approval, *status;
    unsigned char *raw = NULL;
    const char *params[2] = {NULL, NULL}, *state;
    int lengths[2] = {0, (int)t->body_size}, formats[2] = {0, 1};
    char *envelope = NULL, *error = NULL;
    const char *metadata = NULL, *json = NULL;
    PGresult *result = NULL;
    (void)log;

    if (!request_current(t))
        goto done;
    if (t->upload) {
        envelope = cJSON_PrintUnformatted(input);
        if (!envelope)
            goto done;
        params[0] = envelope;
        result = blackout_query_checked(t->dsn, preflight, 1, params, NULL, NULL, request_current, t);
        if (!result || PQresultStatus(result) != PGRES_TUPLES_OK || PQntuples(result) != 1)
            goto db_error;
        approval = cJSON_Parse(PQgetvalue(result, 0, 0));
        status = cJSON_GetObjectItemCaseSensitive(approval, "status");
        if (!cJSON_IsNumber(status) || status->valueint != 204) {
            cJSON_Delete(approval);
            goto checked_result;
        }
        cJSON_Delete(approval);
        PQclear(result);
        result = NULL;
        if (!request_current(t))
            goto done;
    }
    if (t->body_size || t->upload) {
        raw = read_body(t);
        if (!raw)
            goto done;
        headers = cJSON_GetObjectItemCaseSensitive(input, "headers");
        type = cJSON_GetObjectItemCaseSensitive(headers, "content-type");
        if (t->upload) {
            params[1] = (char *)raw;
        } else if (cJSON_IsString(type) && form_type(type->valuestring)) {
            form = cJSON_AddObjectToObject(input, "body");
            if (!form)
                goto done;
            if (!blackout_args(form, (char *)raw, t->body_size))
                goto invalid;
        } else {
            /* PostgreSQL validates JSON syntax and original number tokens.
             * Avoid constructing an unbounded cJSON node tree just to discard it. */
            if (memchr(raw, 0, t->body_size) || raw[strspn((char *)raw, " \r\n\t")] != '{')
                goto invalid;
            params[1] = (char *)raw;
        }
    }
    if (!envelope)
        envelope = cJSON_PrintUnformatted(input);
    if (!envelope)
        goto done;
    params[0] = envelope;
    result = blackout_query_checked(t->dsn, t->upload ? upload : normal, 2, params,
                                    t->upload ? lengths : NULL, t->upload ? formats : NULL,
                                    request_current, t);
    if (!result || PQresultStatus(result) != PGRES_TUPLES_OK || PQntuples(result) != 1)
        goto db_error;
checked_result:
    if (!blackout_wal_read(&t->wal))
        goto done;
    t->committed = 1;
    metadata = PQgetvalue(result, 0, 0);
    if (!PQgetisnull(result, 0, 1))
        json = PQgetvalue(result, 0, 1);
    goto finish;

db_error:
    state = result ? PQresultErrorField(result, PG_DIAG_SQLSTATE) : NULL;
    if (state)
        memcpy(t->sqlstate, state, 5);
    metadata = error = blackout_error_response(result);
    goto finish;
invalid:
    metadata = "{\"status\":400,\"body\":{\"error\":{\"code\":\"invalid_json\",\"message\":\"Invalid request body\"}}}";
finish:
    path = cJSON_GetObjectItemCaseSensitive(input, "path");
    t->failed = !metadata || !render(t, metadata, json, !strcmp(path->valuestring, "/oauth2/token"));
done:
    if (!t->response)
        t->failed = 1;
    PQclear(result);
    free(error);
    free(raw);
    free(envelope);
    cJSON_Delete(t->request_json);
    t->request_json = NULL;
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

static void blackout_dispatch(blackout_lane *lane);

static void blackout_complete(ngx_event_t *event)
{
    blackout_task *t = event->data;
    ngx_http_request_t *r = t->request;
    cJSON *value;
    const char *type;
    ngx_buf_t *buffer;
    ngx_chain_t chain;
    ngx_int_t rc = NGX_HTTP_SERVICE_UNAVAILABLE;
    const char *names[][2] = {{"cookie", "Set-Cookie"}, {"location", "Location"},
                              {"sha256", "X-Content-SHA256"}, {"disposition", "Content-Disposition"},
                              {"next_cursor", "X-Next-Cursor"}};
    size_t i;

    if (event->timedout && !t->awaiting_flush) {
        /* Once posted, the task owns request pool data until it returns. A
         * non-cancelable timer keeps the exiting worker alive in the meantime. */
        event->timedout = 0;
        ngx_add_timer(event, 10000);
        return;
    }

    if (t->slot) {
        if (!t->failed) {
            output_reserved -= t->output_charge - t->payload_size;
            t->output_charge = t->payload_size;
        }
        t->slot = 0;
        t->lane->running--;
        blackout_dispatch(t->lane);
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
        r->connection->write->handler(r->connection->write);
        return;
    }

    if (t->expired)
        goto done;
    if (t->failed || !t->response) {
        ngx_log_error(NGX_LOG_ERR, r->connection->log, 0,
                      "blackout database request failed (SQLSTATE %s)", t->sqlstate);
        goto done;
    }

    value = cJSON_GetObjectItemCaseSensitive(t->response, "status");
    r->headers_out.status = cJSON_IsNumber(value) ? (ngx_uint_t)value->valueint : 200;
    for (i = 0; i < sizeof(names) / sizeof(names[0]); i++) {
        value = cJSON_GetObjectItemCaseSensitive(t->response, names[i][0]);
        if (cJSON_IsString(value) && set_header(r, names[i][1], value->valuestring) != NGX_OK)
            goto done;
    }

    value = cJSON_GetObjectItemCaseSensitive(t->response, "type");
    type = cJSON_IsString(value) ? value->valuestring : "application/json; charset=utf-8";
    r->headers_out.content_type.len = strlen(type);
    r->headers_out.content_type.data = (u_char *)type;
    r->headers_out.content_length_n = (off_t)t->payload_size;
    rc = ngx_http_send_header(r);
    if (rc == NGX_ERROR || rc > NGX_OK || r->header_only)
        goto done;

    buffer = ngx_calloc_buf(r->pool);
    if (!buffer) {
        rc = NGX_HTTP_INTERNAL_SERVER_ERROR;
        goto done;
    }

    buffer->pos = t->payload;
    buffer->last = t->payload + t->payload_size;
    buffer->memory = t->payload_size != 0;
    buffer->last_buf = 1;
    chain.buf = buffer;
    chain.next = NULL;
    rc = ngx_http_output_filter(r, &chain);

done:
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

static void unqueue(blackout_task *t)
{
    if (t->queued) {
        ngx_queue_remove(&t->queue);
        t->queued = 0;
    }
    if (t->queue_timer.timer_set)
        ngx_del_timer(&t->queue_timer);
}

static void release_request(void *data)
{
    blackout_task *t = data;
    unqueue(t);
    input_reserved -= t->input_charge;
    output_reserved -= t->output_charge;
    cJSON_Delete(t->request_json);
    cJSON_Delete(t->response);
    free(t->payload);
}

static void cancel_request(void *data)
{
    blackout_task *t = data;
    atomic_store(&t->cancelled, 1);
}

static void queue_timeout(ngx_event_t *event)
{
    blackout_task *t = event->data;
    unqueue(t);
    ngx_http_finalize_request(t->request, NGX_HTTP_SERVICE_UNAVAILABLE);
}

static void blackout_dispatch(blackout_lane *lane)
{
    while (lane->running < lane->capacity && !ngx_queue_empty(&lane->queue)) {
        blackout_task *t = ngx_queue_data(ngx_queue_head(&lane->queue), blackout_task, queue);
        ngx_http_request_t *r = t->request;
        size_t charge = t->download ? FILE_LIMIT : RESPONSE_LIMIT;

        unqueue(t);
        if (r->main->terminated)
            continue;
        if (t->deadline <= monotonic_ms() || charge > OUTPUT_BUDGET - output_reserved) {
            ngx_http_finalize_request(r, NGX_HTTP_SERVICE_UNAVAILABLE);
            continue;
        }
        /* Reserve before executing a possible mutation. Slow sends retain their
         * actual payload reservation until nginx destroys the request pool. */
        output_reserved += charge;
        t->output_charge = charge;
        t->generation = blackout_wal_acquire();
        if (ngx_thread_task_post(lane->pool, t->task) != NGX_OK) {
            blackout_wal_release();
            ngx_http_finalize_request(r, NGX_HTTP_SERVICE_UNAVAILABLE);
            continue;
        }
        lane->running++;
        t->slot = 1;
        r->main->blocked++;
        r->aio = 1;
        ngx_add_timer(&t->task->event, 10000);
    }
}

static void blackout_body(ngx_http_request_t *r)
{
    blackout_task *t = ngx_http_get_module_ctx(r, ngx_http_blackout_module);
    ngx_chain_t *cl;
    size_t limit = t->upload ? FILE_LIMIT : BODY_LIMIT;
    t->body = r->request_body ? r->request_body->bufs : NULL;
    for (cl = t->body; cl; cl = cl->next) {
        off_t size = ngx_buf_size(cl->buf);
        if (size < 0 || (uint64_t)size > limit - t->body_size) {
            ngx_http_finalize_request(r, NGX_HTTP_REQUEST_ENTITY_TOO_LARGE);
            return;
        }
        t->body_size += size;
    }

    r->read_event_handler = ngx_http_test_reading;
    if (ngx_handle_read_event(r->connection->read, 0) != NGX_OK) {
        ngx_http_finalize_request(r, NGX_HTTP_INTERNAL_SERVER_ERROR);
        return;
    }
    t->deadline = monotonic_ms() + QUEUE_TIMEOUT;
    t->queue_timer.handler = queue_timeout;
    t->queue_timer.data = t;
    t->queue_timer.log = r->connection->log;
    ngx_queue_insert_tail(&t->lane->queue, &t->queue);
    t->queued = 1;
    ngx_add_timer(&t->queue_timer, QUEUE_TIMEOUT);
    blackout_dispatch(t->lane);
}

static ngx_int_t blackout_handler(ngx_http_request_t *r)
{
    blackout_conf *conf = ngx_http_get_module_loc_conf(r, ngx_http_blackout_module);
    ngx_thread_task_t *task;
    blackout_task *t;
    ngx_pool_cleanup_t *cleanup;
    ngx_http_cleanup_t *cancel;
    ngx_list_part_t *part;
    ngx_table_elt_t *h;
    ngx_uint_t i;
    const char *key;
    cJSON *headers, *query;
    ngx_int_t rc;
    int collection = r->uri.len == sizeof("/api/files") - 1 &&
                     !ngx_strncmp(r->uri.data, "/api/files", r->uri.len);
    int upload = collection && r->method == NGX_HTTP_POST;
    size_t limit = upload ? FILE_LIMIT : BODY_LIMIT;
    size_t charge = 64 * 1024;

    if (r->method_name.len == sizeof("CHECK_UPLOAD") - 1 &&
        !ngx_strncmp(r->method_name.data, "CHECK_UPLOAD", r->method_name.len))
        return NGX_HTTP_NOT_ALLOWED;
    if (r->headers_in.content_length_n > (off_t)limit)
        return NGX_HTTP_REQUEST_ENTITY_TOO_LARGE;
    if (r->headers_in.chunked)
        charge += limit;
    else if (r->headers_in.content_length_n > 0)
        charge += (size_t)r->headers_in.content_length_n;
    if (charge > INPUT_BUDGET - input_reserved)
        return NGX_HTTP_SERVICE_UNAVAILABLE;

    task = ngx_thread_task_alloc(r->pool, sizeof(blackout_task));
    cleanup = ngx_pool_cleanup_add(r->pool, 0);
    cancel = ngx_http_cleanup_add(r, 0);
    if (!task || !cleanup || !cancel)
        return NGX_HTTP_INTERNAL_SERVER_ERROR;
    t = task->ctx;
    t->request = r;
    t->task = task;
    t->lane = conf->lane;
    t->dsn = (char *)conf->dsn.data;
    t->upload = upload;
    t->download = r->method == NGX_HTTP_GET && r->uri.len > sizeof("/api/files/") - 1 &&
                  !ngx_strncmp(r->uri.data, "/api/files/", sizeof("/api/files/") - 1);
    t->client_fd = r->connection->fd;
    atomic_init(&t->cancelled, 0);
    t->input_charge = charge;
    input_reserved += charge;
    cleanup->data = t;
    cleanup->handler = release_request;
    cancel->data = t;
    cancel->handler = cancel_request;
    task->handler = blackout_work;
    task->event.handler = blackout_complete;
    task->event.data = t;
    task->event.log = r->connection->log;
    ngx_http_set_ctx(r, t, ngx_http_blackout_module);

    t->request_json = cJSON_CreateObject();
    if (!t->request_json ||
        !(headers = cJSON_AddObjectToObject(t->request_json, "headers")) ||
        !(query = cJSON_AddObjectToObject(t->request_json, "query")))
        return NGX_HTTP_INTERNAL_SERVER_ERROR;
    if (!blackout_args(query, (char *)r->args.data, r->args.len) ||
        !add_string(t->request_json, "method", r->method_name.data, r->method_name.len) ||
        !add_string(t->request_json, "path", r->uri.data, r->uri.len) ||
        !add_string(t->request_json, "peer", r->connection->addr_text.data, r->connection->addr_text.len))
        return NGX_HTTP_BAD_REQUEST;
    for (part = &r->headers_in.headers.part; part; part = part->next) {
        h = part->elts;
        for (i = 0; i < part->nelts; i++) {
            key = application_header(&h[i]);
            if (key && !add_string(headers, key, h[i].value.data, h[i].value.len))
                return NGX_HTTP_BAD_REQUEST;
        }
    }
    rc = ngx_http_read_client_request_body(r, blackout_body);
    return rc >= NGX_HTTP_SPECIAL_RESPONSE ? rc : NGX_DONE;
}
