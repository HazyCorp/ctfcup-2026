#include "http.h"
#include "files.h"
#include "pages.h"
#include <ctype.h>
#include <dirent.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define NAME_MAX_LEN 64
#define FILE_MAX 4096
#define RECEIPT_LEN 32

static const char *uploads_dir(void)
{
    const char *s = getenv("WS_UPLOADS");
    return (s && *s) ? s : "./uploads";
}

static long uploads_ttl(void)
{
    const char *s = getenv("WS_TTL");
    return (s && *s) ? atol(s) : 2400;
}

static int valid_name(const char *n)
{
    size_t l = strlen(n);
    if (!l || l > NAME_MAX_LEN) return 0;
    if (!isalnum((unsigned char)n[0])) return 0;
    if (strstr(n, "..")) return 0;
    for (const char *p = n; *p; p++)
        if (!isalnum((unsigned char)*p) && *p != '.' && *p != '-' && *p != '_')
            return 0;
    return 1;
}

static void new_receipt(char out[RECEIPT_LEN + 1])
{
    static const char hexd[] = "0123456789abcdef";
    unsigned char raw[16];
    FILE *f = fopen("/dev/urandom", "rb");
    if (!f || fread(raw, 1, 16, f) != 16) {
        if (f) fclose(f);
        out[0] = 0;
        return;
    }
    fclose(f);
    for (int i = 0; i < 16; i++) {
        out[i * 2] = hexd[raw[i] >> 4];
        out[i * 2 + 1] = hexd[raw[i] & 0x0F];
    }
    out[RECEIPT_LEN] = 0;
}

static void cleanup_old(const char *dir)
{
    DIR *d = opendir(dir);
    if (!d) return;
    long ttl = uploads_ttl();
    time_t now = time(NULL);
    struct dirent *de;
    char path[1200];
    while ((de = readdir(d)) != NULL) {
        if (!strcmp(de->d_name, ".") || !strcmp(de->d_name, "..")) continue;
        snprintf(path, sizeof(path), "%s/%s", dir, de->d_name);
        struct stat st;
        if (stat(path, &st) == 0 && S_ISREG(st.st_mode) &&
            now - st.st_mtime > ttl)
            unlink(path);
    }
    closedir(d);
}

void p_upload(int fd, const request *r, const char *name)
{
    if (strcmp(r->method, "POST")) { resp_text(fd, 405, "method not allowed"); return; }
    if (!valid_name(name)) { resp_text(fd, 400, "bad name"); return; }
    if (!r->body || !r->body_len || r->body_len > FILE_MAX) {
        resp_text(fd, 400, "bad file");
        return;
    }

    const char *dir = uploads_dir();
    mkdir(dir, 0755);
    cleanup_old(dir);

    char receipt[RECEIPT_LEN + 1];
    new_receipt(receipt);
    if (!receipt[0]) { resp_text(fd, 500, "no entropy"); return; }

    char path[1200];
    snprintf(path, sizeof(path), "%s/%s", dir, name);
    FILE *f = fopen(path, "wb");
    if (!f) { resp_text(fd, 500, "write failed"); return; }
    fwrite(receipt, 1, RECEIPT_LEN, f);
    fputc('\n', f);
    fwrite(r->body, 1, r->body_len, f);
    fclose(f);

    strbuf out;
    sb_init(&out);
    sb_addf(&out, "{\"name\":\"%s\",\"receipt\":\"%s\"}", name, receipt);
    resp_send(fd, 200, "application/json", &out, "");
    sb_free(&out);
}

void p_download(int fd, const request *r)
{
    const char *name = req_query(r, "name");
    const char *receipt = req_query(r, "receipt");
    if (!name || !valid_name(name)) { resp_text(fd, 400, "bad name"); return; }
    if (!receipt || strlen(receipt) != RECEIPT_LEN) {
        resp_text(fd, 403, "bad receipt");
        return;
    }

    char path[1200];
    snprintf(path, sizeof(path), "%s/%s", uploads_dir(), name);
    FILE *f = fopen(path, "rb");
    if (!f) { resp_text(fd, 404, "not found"); return; }
    static const size_t buf_sz = RECEIPT_LEN + 1 + FILE_MAX;
    char *data = malloc(buf_sz);
    if (!data) { fclose(f); resp_text(fd, 500, "oom"); return; }
    size_t n = fread(data, 1, buf_sz, f);
    fclose(f);

    if (n < RECEIPT_LEN + 1 || data[RECEIPT_LEN] != '\n' ||
        memcmp(data, receipt, RECEIPT_LEN) != 0) {
        free(data);
        resp_text(fd, 403, "bad receipt");
        return;
    }

    strbuf out;
    sb_init(&out);
    out.buf = data + RECEIPT_LEN + 1;
    out.len = n - RECEIPT_LEN - 1;
    resp_send(fd, 200, "application/octet-stream", &out, "");
    free(data);
}

void p_providers(int fd, const request *r)
{
    strbuf b;
    sb_init(&b);
    layout(&b, "Провайдеры данных — Wind Station", 0);
    sb_add(&b,
        "<section class=\"authpage\"><div class=\"wrap\">"
        "<div class=\"card auth-card\">"
        "<h2>Провайдеры данных</h2>\n"
        "<p class=\"sub\">Подтяни свежую сводку с внешнего метеo-провайдера. "
        "Укажи идентификатор фида — покажем последний отчёт.</p>\n"
        "<form method=\"get\" action=\"/providers\">\n"
        "<label>Идентификатор фида<input name=\"feed\" type=\"text\" maxlength=\"128\" "
        "placeholder=\"open-meteo\" required></label>\n"
        "<button class=\"btn primary\" type=\"submit\">Загрузить</button>\n"
        "</form>\n");

    const char *feed = req_query(r, "feed");
    if (feed && *feed && strlen(feed) <= 128 && !strstr(feed, "..")) {
        char cmd[360];
        snprintf(cmd, sizeof(cmd),
                 "curl -sS -m 4 https://feeds.windstation.test/%s.json 2>&1", feed);
        strbuf out;
        sb_init(&out);
        FILE *pp = popen(cmd, "r");
        if (pp) {
            char line[512];
            while (fgets(line, sizeof(line), pp) && out.len < 65536)
                sb_escape(&out, line);
            pclose(pp);
        }
        sb_add(&b, "<h3>Ответ провайдера</h3><pre class=\"pingout\">");
        sb_add(&b, out.buf ? out.buf : "");
        sb_add(&b, "</pre>\n");
        sb_free(&out);
    }

    sb_add(&b, "</div></div></section>\n");
    layout_end(&b);
    resp_html(fd, &b);
    sb_free(&b);
}
