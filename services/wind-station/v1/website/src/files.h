#ifndef FILES_H
#define FILES_H
#include "http.h"

void p_upload(int fd, const request *r, const char *name);
void p_download(int fd, const request *r);
void p_providers(int fd, const request *r);

#endif
