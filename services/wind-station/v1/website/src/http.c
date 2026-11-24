#include "http.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <ctype.h>
#include <stdarg.h>
#include <unistd.h>
#include <sys/socket.h>


static void sb_need(strbuf *b, size_t n)
{
    if (b->len + n + 1 > b->cap) {
        size_t c = b->cap ? b->cap : 8192;
        while (c < b->len + n + 1) c *= 2;
        b->buf = realloc(b->buf, c);
        if (!b->buf) { perror("realloc"); exit(1); }
        b->cap = c;
        if (!b->len) b->buf[0] = 0;
    }
}

void sb_init(strbuf *b) { b->buf = NULL; b->len = 0; b->cap = 0; }

void sb_free(strbuf *b)
{
    free(b->buf); b->buf = NULL; b->len = b->cap = 0;
}

void sb_add(strbuf *b, const char *s)
{
    size_t n = strlen(s);
    sb_need(b, n);
    memcpy(b->buf + b->len, s, n);
    b->len += n;
    b->buf[b->len] = 0;
}

void sb_addf(strbuf *b, const char *fmt, ...)
{
    va_list ap, a2;
    va_start(ap, fmt);
    va_copy(a2, ap);
    int n = vsnprintf(NULL, 0, fmt, a2);
    va_end(a2);
    if (n < 0) { va_end(ap); return; }
    sb_need(b, (size_t)n);
    vsnprintf(b->buf + b->len, b->cap - b->len, fmt, ap);
    va_end(ap);
    b->len += (size_t)n;
}

void sb_escape(strbuf *b, const char *s)
{
    for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
        switch (*p) {
        case '&':  sb_add(b, "&amp;");  break;
        case '<':  sb_add(b, "&lt;");   break;
        case '>':  sb_add(b, "&gt;");   break;
        case '"':  sb_add(b, "&quot;"); break;
        case '\'': sb_add(b, "&#39;");  break;
        default: {
            char c[2] = { (char)*p, 0 };
            sb_add(b, c);
        }
        }
    }
}

void sb_json_str(strbuf *b, const char *s)
{
    sb_add(b, "\"");
    for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
        switch (*p) {
        case '"':  sb_add(b, "\\\""); break;
        case '\\': sb_add(b, "\\\\"); break;
        case '\n': sb_add(b, "\\n");  break;
        case '\r': sb_add(b, "\\r");  break;
        case '\t': sb_add(b, "\\t");  break;
        default:
            if (*p < 0x20) sb_addf(b, "\\u%04x", *p);
            else { char c[2] = { (char)*p, 0 }; sb_add(b, c); }
        }
    }
    sb_add(b, "\"");
}


static int hexval(int c)
{
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

void url_decode(char *s)
{
    char *d = s;
    for (char *p = s; *p; p++) {
        if (*p == '+') *d++ = ' ';
        else if (*p == '%' && hexval(p[1]) >= 0 && hexval(p[2]) >= 0) {
            *d++ = (char)(hexval(p[1]) * 16 + hexval(p[2]));
            p += 2;
        } else *d++ = *p;
    }
    *d = 0;
}


static void add_kv(kv *arr, int *n, const char *pair)
{
    if (*n >= MAXKV) return;
    const char *eq = strchr(pair, '=');
    size_t kl = eq ? (size_t)(eq - pair) : strlen(pair);
    if (kl == 0 || kl >= KV_KEY) return;
    memcpy(arr[*n].k, pair, kl);
    arr[*n].k[kl] = 0;
    url_decode(arr[*n].k);
    if (eq) {
        strncpy(arr[*n].v, eq + 1, KV_VAL - 1);
        arr[*n].v[KV_VAL - 1] = 0;
        url_decode(arr[*n].v);
    } else arr[*n].v[0] = 0;
    (*n)++;
}

static void parse_qs(char *s, kv *arr, int *n)
{
    char *save = NULL;
    for (char *t = strtok_r(s, "&", &save); t; t = strtok_r(NULL, "&", &save))
        add_kv(arr, n, t);
}

static void copy_header_value(char *dst, size_t dst_sz, const char *v)
{
    size_t i = 0;
    while (v[i] && v[i] != '\r' && v[i] != '\n' && i + 1 < dst_sz) {
        dst[i] = v[i];
        i++;
    }
    dst[i] = 0;
}

const char *req_query(const request *r, const char *k)
{
    for (int i = 0; i < r->nq; i++)
        if (!strcmp(r->q[i].k, k)) return r->q[i].v;
    return NULL;
}

const char *req_form(const request *r, const char *k)
{
    for (int i = 0; i < r->nf; i++)
        if (!strcmp(r->f[i].k, k)) return r->f[i].v;
    return NULL;
}

long req_query_int(const request *r, const char *k, long dflt)
{
    const char *v = req_query(r, k);
    return (v && *v) ? atol(v) : dflt;
}

int http_parse(int fd, request *r)
{
    memset(r, 0, sizeof(*r));

    static const size_t HDR_MAX = 32768;
    char *hdr = malloc(HDR_MAX);
    if (!hdr) return -1;
    size_t hl = 0;
    for (;;) {
        if (hl + 1 >= HDR_MAX) { free(hdr); return -1; }
        ssize_t n = recv(fd, hdr + hl, 1, 0);
        if (n <= 0) { free(hdr); return -1; }
        hl++;
        hdr[hl] = 0;
        if (hl >= 4 && !memcmp(hdr + hl - 4, "\r\n\r\n", 4)) break;
    }


    char proto[16];
    if (sscanf(hdr, "%7s %511s %15s", r->method, r->path, proto) != 3) {
        free(hdr);
        return -1;
    }
    strncpy(r->target, r->path, sizeof(r->target) - 1);
    char *qmark = strchr(r->path, '?');
    if (qmark) {
        char qs[2048];
        strncpy(qs, qmark + 1, sizeof(qs) - 1);
        qs[sizeof(qs) - 1] = 0;
        *qmark = 0;
        parse_qs(qs, r->q, &r->nq);
    }

    long clen = 0;
    char *p = strstr(hdr, "\r\n");
    while (p && p < hdr + hl - 4) {
        p += 2;
        char *eol = strstr(p, "\r\n");
        if (!eol) break;
        if (!strncasecmp(p, "Content-Length:", 15))
            clen = atol(p + 15);
        else if (!strncasecmp(p, "Content-Type:", 13)) {
            const char *v = p + 13;
            while (*v == ' ') v++;
            copy_header_value(r->ctype, sizeof(r->ctype), v);
        } else if (!strncasecmp(p, "Authorization:", 14)) {
            const char *v = p + 14;
            while (*v == ' ') v++;
            copy_header_value(r->auth, sizeof(r->auth), v);
        } else if (!strncasecmp(p, "Cookie:", 7)) {
            char *s = strstr(p, "sid=");
            if (s && s < eol) {
                s += 4;
                size_t i = 0;
                while (s[i] && s[i] != ';' && i < sizeof(r->sid) - 1) {
                    if (isalnum((unsigned char)s[i])) r->sid[i] = s[i];
                    else { r->sid[0] = 0; break; }
                    i++;
                }
                r->sid[i] = 0;
            }
        }
        p = eol;
    }

    if (clen > 0) {
        if (clen > 65536) { free(hdr); return -1; }
        r->body = malloc((size_t)clen + 1);
        if (!r->body) { free(hdr); return -1; }
        size_t got = 0;
        while (got < (size_t)clen) {
            ssize_t n = recv(fd, r->body + got, (size_t)clen - got, 0);
            if (n <= 0) { free(r->body); r->body = NULL; free(hdr); return -1; }
            got += (size_t)n;
        }
        r->body[clen] = 0;
        r->body_len = (size_t)clen;
        if (!strcmp(r->method, "POST")) {
            char *copy = malloc((size_t)clen + 1);
            if (copy) {
                memcpy(copy, r->body, (size_t)clen + 1);
                parse_qs(copy, r->f, &r->nf);
                free(copy);
            }
        }
    }
    free(hdr);
    return 0;
}


static const char *status_text(int c)
{
    switch (c) {
    case 200: return "OK";
    case 201: return "Created";
    case 204: return "No Content";
    case 302: return "Found";
    case 400: return "Bad Request";
    case 401: return "Unauthorized";
    case 403: return "Forbidden";
    case 404: return "Not Found";
    case 409: return "Conflict";
    case 422: return "Unprocessable Entity";
    case 500: return "Internal Server Error";
    case 502: return "Bad Gateway";
    default:  return "OK";
    }
}

void resp_send(int fd, int status, const char *ctype, strbuf *body,
               const char *extra)
{
    size_t len = body && body->buf ? body->len : 0;
    dprintf(fd,
        "HTTP/1.1 %d %s\r\n"
        "Content-Type: %s; charset=utf-8\r\n"
        "Content-Length: %zu\r\n"
        "Cache-Control: no-store\r\n"
        "Connection: close\r\n"
        "%s"
        "\r\n",
        status, status_text(status), ctype, len, extra ? extra : "");
    size_t off = 0;
    while (off < len) {
        ssize_t n = send(fd, body->buf + off, len - off, MSG_NOSIGNAL);
        if (n <= 0) break;
        off += (size_t)n;
    }
}

void resp_html(int fd, strbuf *body) { resp_send(fd, 200, "text/html", body, ""); }
void resp_json(int fd, strbuf *body) { resp_send(fd, 200, "application/json", body, ""); }

void resp_text(int fd, int status, const char *body)
{
    strbuf b;
    sb_init(&b);
    sb_add(&b, body);
    resp_send(fd, status, "text/plain", &b, "");
    sb_free(&b);
}

void resp_redirect(int fd, const char *loc)
{
    resp_redirect_cookie(fd, loc, NULL);
}

void resp_redirect_cookie(int fd, const char *loc, const char *sid)
{
    char extra[512];
    if (sid)
        snprintf(extra, sizeof(extra),
                 "Location: %s\r\nSet-Cookie: sid=%s; Path=/; HttpOnly; SameSite=Lax\r\n",
                 loc, sid);
    else
        snprintf(extra, sizeof(extra), "Location: %s\r\n", loc);
    dprintf(fd,
        "HTTP/1.1 302 Found\r\n"
        "Content-Type: text/html; charset=utf-8\r\n"
        "Content-Length: 0\r\n"
        "Connection: close\r\n"
        "%s"
        "\r\n", extra);
}
