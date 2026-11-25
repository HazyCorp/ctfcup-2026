#ifndef PAGES_H
#define PAGES_H
#include "http.h"

void layout(strbuf *b, const char *title, int home);
void layout_end(strbuf *b);

void p_home(int fd);
void p_login(int fd);
void p_register(int fd);
void p_cabinet(int fd);
void p_feed(int fd);
void p_static(int fd, const char *rel);
void p_health(int fd);
void p_404(int fd);

#endif
