#ifndef HTTP_H
#define HTTP_H
#include <stddef.h>


typedef struct { char *buf; size_t len, cap; } strbuf;

void sb_init(strbuf *b);
void sb_free(strbuf *b);
void sb_add(strbuf *b, const char *s);
void sb_addf(strbuf *b, const char *fmt, ...);
void sb_escape(strbuf *b, const char *s);
void sb_json_str(strbuf *b, const char *s);


#define MAXKV 24
#define KV_KEY 64
#define KV_VAL 2048

typedef struct { char k[KV_KEY]; char v[KV_VAL]; } kv;

typedef struct {
    char method[8];
    char path[512];
    char target[600];
    char ctype[128];
    char auth[320];
    kv   q[MAXKV]; int nq;
    kv   f[MAXKV]; int nf;
    char sid[128];
    char *body; size_t body_len;
} request;

const char *req_query(const request *r, const char *k);
const char *req_form(const request *r, const char *k);
long req_query_int(const request *r, const char *k, long dflt);

int  http_parse(int fd, request *r);
void url_decode(char *s);


void resp_send(int fd, int status, const char *ctype, strbuf *body,
               const char *extra_headers);
void resp_html(int fd, strbuf *body);
void resp_json(int fd, strbuf *body);
void resp_text(int fd, int status, const char *body);
void resp_redirect(int fd, const char *loc);
void resp_redirect_cookie(int fd, const char *loc, const char *sid);

#endif
