#include "http.h"
#include "files.h"
#include "pages.h"
#include "proxy.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <signal.h>
#include <pthread.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>

#define BACKLOG 256

static void handle(int fd)
{
    request *r = malloc(sizeof *r);
    if (!r) return;
    if (http_parse(fd, r) != 0) { free(r); return; }

    const char *p = r->path;
    if (!strncmp(p, "/api", 4) && (p[4] == '/' || p[4] == 0))
        p_api(fd, r);
    else if (!strcmp(p, "/"))
        p_home(fd);
    else if (!strcmp(p, "/login"))
        p_login(fd);
    else if (!strcmp(p, "/register"))
        p_register(fd);
    else if (!strcmp(p, "/cabinet"))
        p_cabinet(fd);
    else if (!strcmp(p, "/feed"))
        p_feed(fd);
    else if (!strncmp(p, "/upload/", 8))
        p_upload(fd, r, p + 8);
    else if (!strcmp(p, "/download"))
        p_download(fd, r);
    else if (!strcmp(p, "/providers"))
        p_providers(fd, r);
    else if (!strcmp(p, "/healthz"))
        p_health(fd);
    else if (!strncmp(p, "/static/", 8))
        p_static(fd, p + 8);
    else
        p_404(fd);

    free(r->body);
    free(r);
}

static void *conn_thread(void *arg)
{
    int fd = (int)(long)arg;
    handle(fd);
    close(fd);
    return NULL;
}

int main(void)
{
    signal(SIGPIPE, SIG_IGN);

    int port = 8080;
    const char *e = getenv("PORT");
    if (e && *e) port = atoi(e);

    int ls = socket(AF_INET, SOCK_STREAM, 0);
    if (ls < 0) { perror("socket"); return 1; }
    int on = 1;
    setsockopt(ls, SOL_SOCKET, SO_REUSEADDR, &on, sizeof(on));

    struct sockaddr_in sa = {0};
    sa.sin_family = AF_INET;
    sa.sin_addr.s_addr = htonl(INADDR_ANY);
    sa.sin_port = htons((unsigned short)port);
    if (bind(ls, (struct sockaddr *)&sa, sizeof(sa)) < 0) {
        perror("bind");
        return 1;
    }
    if (listen(ls, BACKLOG) < 0) {
        perror("listen");
        return 1;
    }
    fprintf(stderr, "wind-landing: listening on :%d\n", port);

    for (;;) {
        int fd = accept(ls, NULL, NULL);
        if (fd < 0) continue;
        pthread_t t;
        pthread_attr_t at;
        pthread_attr_init(&at);
        pthread_attr_setdetachstate(&at, PTHREAD_CREATE_DETACHED);
        if (pthread_create(&t, &at, conn_thread, (void *)(long)fd) != 0)
            close(fd);
        pthread_attr_destroy(&at);
    }
    return 0;
}
