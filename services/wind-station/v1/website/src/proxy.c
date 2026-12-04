#include "http.h"
#include "proxy.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <unistd.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/time.h>

#define RESP_MAX (2 * 1024 * 1024)
#define BACKEND_TIMEOUT_SEC 15

static const char *backend_spec(void)
{
    const char *s = getenv("WS_BACKEND");
    return (s && *s) ? s : "127.0.0.1:8080";
}

static int connect_with_timeout(int s, const struct sockaddr *addr, socklen_t len)
{
    int flags = fcntl(s, F_GETFL, 0);
    if (flags < 0) return -1;
    if (fcntl(s, F_SETFL, flags | O_NONBLOCK) < 0) return -1;
    if (connect(s, addr, len) == 0)
        return fcntl(s, F_SETFL, flags);
    if (errno != EINPROGRESS) return -1;
    struct pollfd pfd;
    pfd.fd = s;
    pfd.events = POLLOUT;
    pfd.revents = 0;
    if (poll(&pfd, 1, BACKEND_TIMEOUT_SEC * 1000) <= 0) return -1;
    int err = 0;
    socklen_t err_len = sizeof(err);
    if (getsockopt(s, SOL_SOCKET, SO_ERROR, &err, &err_len) < 0 || err != 0)
        return -1;
    return fcntl(s, F_SETFL, flags);
}

static int backend_connect(const char *spec, char *host_out, size_t host_sz)
{
    char host[256];
    const char *colon = strrchr(spec, ':');
    int port = 80;
    if (colon && colon > spec) {
        size_t hl = (size_t)(colon - spec);
        if (hl >= sizeof(host)) hl = sizeof(host) - 1;
        memcpy(host, spec, hl);
        host[hl] = 0;
        port = atoi(colon + 1);
        if (port <= 0) port = 80;
    } else {
        snprintf(host, sizeof(host), "%s", spec);
    }
    if (host_out && host_sz)
        snprintf(host_out, host_sz, "%s", host);

    struct addrinfo hints = {0}, *ai = NULL;
    hints.ai_family = AF_INET;
    hints.ai_socktype = SOCK_STREAM;
    char port_str[8];
    snprintf(port_str, sizeof(port_str), "%d", port);
    if (getaddrinfo(host, port_str, &hints, &ai) != 0 || !ai)
        return -1;
    int s = socket(ai->ai_family, ai->ai_socktype, ai->ai_protocol);
    if (s < 0) { freeaddrinfo(ai); return -1; }
    struct timeval tv = { BACKEND_TIMEOUT_SEC, 0 };
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    if (connect_with_timeout(s, ai->ai_addr, ai->ai_addrlen) < 0) {
        close(s);
        freeaddrinfo(ai);
        return -1;
    }
    freeaddrinfo(ai);
    return s;
}

static int send_all(int fd, const char *buf, size_t len)
{
    size_t off = 0;
    while (off < len) {
        ssize_t n = send(fd, buf + off, len - off, MSG_NOSIGNAL);
        if (n <= 0) return -1;
        off += (size_t)n;
    }
    return 0;
}

static char *recv_all(int fd, size_t *out_len)
{
    size_t cap = 8192, len = 0;
    char *buf = malloc(cap);
    if (!buf) return NULL;
    for (;;) {
        if (len + 4096 > cap) {
            cap *= 2;
            if (cap > RESP_MAX) { free(buf); return NULL; }
            char *nb = realloc(buf, cap);
            if (!nb) { free(buf); return NULL; }
            buf = nb;
        }
        ssize_t n = recv(fd, buf + len, cap - len, 0);
        if (n < 0) { free(buf); return NULL; }
        if (n == 0) break;
        len += (size_t)n;
    }
    *out_len = len;
    return buf;
}

static int find_header(const char *resp, size_t hdr_len, const char *name,
                       char *out, size_t out_sz)
{
    char line[256];
    const char *p = resp;
    const char *end = resp + hdr_len;
    size_t name_len = strlen(name);
    while (p < end) {
        const char *eol = memchr(p, '\n', (size_t)(end - p));
        if (!eol) eol = end;
        size_t ll = (size_t)(eol - p);
        if (ll >= sizeof(line)) ll = sizeof(line) - 1;
        memcpy(line, p, ll);
        line[ll] = 0;
        if (ll > name_len && line[name_len] == ':' &&
            strncasecmp(line, name, name_len) == 0) {
            char *v = line + name_len + 1;
            while (*v == ' ' || *v == '\t') v++;
            out[out_sz - 1] = 0;
            snprintf(out, out_sz, "%s", v);
            size_t n = strlen(out);
            while (n > 0 && (out[n - 1] == '\r' || out[n - 1] == '\n' ||
                             out[n - 1] == ' ' || out[n - 1] == '\t'))
                out[--n] = 0;
            return out[0] ? 1 : 0;
        }
        p = eol + 1;
    }
    return 0;
}

void p_api(int fd, const request *r)
{
    char backend_host[256];
    int be = backend_connect(backend_spec(), backend_host, sizeof(backend_host));
    if (be < 0) { resp_text(fd, 502, "bad gateway"); return; }

    strbuf req;
    sb_init(&req);
    sb_addf(&req, "%s %s HTTP/1.1\r\n", r->method, r->target);
    sb_addf(&req, "Host: %s\r\nAccept: */*\r\n", backend_host);
    if (r->ctype[0])
        sb_addf(&req, "Content-Type: %s\r\n", r->ctype);
    if (r->body_len)
        sb_addf(&req, "Content-Length: %zu\r\n", r->body_len);
    else if (!strcmp(r->method, "POST"))
        sb_add(&req, "Content-Length: 0\r\n");
    if (r->auth[0])
        sb_addf(&req, "Authorization: %s\r\n", r->auth);
    if (r->sid[0])
        sb_addf(&req, "Cookie: sid=%s\r\n", r->sid);
    sb_add(&req, "Connection: close\r\n\r\n");

    int rc = send_all(be, req.buf, req.len);
    sb_free(&req);
    if (rc == 0 && r->body_len)
        rc = send_all(be, r->body, r->body_len);
    if (rc < 0) {
        close(be);
        resp_text(fd, 502, "bad gateway");
        return;
    }

    size_t total = 0;
    char *resp = recv_all(be, &total);
    close(be);
    if (!resp || total < 12) { free(resp); resp_text(fd, 502, "bad gateway"); return; }

    char *hdr_end = memmem(resp, total, "\r\n\r\n", 4);
    if (!hdr_end) { free(resp); resp_text(fd, 502, "bad gateway"); return; }
    size_t hdr_len = (size_t)(hdr_end - resp) + 4;

    int code = 0;
    if (sscanf(resp, "HTTP/1.%*1d %d", &code) != 1 || code < 100) {
        free(resp);
        resp_text(fd, 502, "bad gateway");
        return;
    }

    char cl_buf[32] = "", ct_buf[128] = "", te_buf[32] = "";
    int have_cl = find_header(resp, hdr_len, "Content-Length", cl_buf, sizeof(cl_buf));
    int have_ct = find_header(resp, hdr_len, "Content-Type", ct_buf, sizeof(ct_buf));
    int have_te = find_header(resp, hdr_len, "Transfer-Encoding", te_buf, sizeof(te_buf));

    if (have_te || !have_cl) {
        send_all(fd, resp, total);
        free(resp);
        return;
    }

    size_t blen = (size_t)atol(cl_buf);
    if (blen > total - hdr_len) blen = total - hdr_len;
    strbuf body;
    sb_init(&body);
    body.buf = malloc(blen + 1);
    if (!body.buf) { free(resp); resp_text(fd, 502, "bad gateway"); return; }
    memcpy(body.buf, hdr_end + 4, blen);
    body.buf[blen] = 0;
    body.len = blen;
    free(resp);

    resp_send(fd, code, have_ct && ct_buf[0] ? ct_buf : "application/json", &body, "");
    sb_free(&body);
}
