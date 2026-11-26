FROM node:22-alpine@sha256:1314fb30ec37592d5845e5a160d522c0e680972aa534549940b8d73bde88481a AS frontend
WORKDIR /frontend

COPY frontend/package*.json ./
RUN npm ci

COPY frontend/ ./
RUN npm run build

FROM alpine:3.22@sha256:49340b346798875b5592e5d420241f2f9cfba5f47e62ebb1446a1b34734e898f AS native
RUN apk add --no-cache \
      build-base linux-headers pcre2-dev zlib-dev openssl-dev \
      postgresql-dev cjson-dev curl

WORKDIR /build
COPY modules/ /build/modules/

RUN curl -fsSLO https://nginx.org/download/nginx-1.28.0.tar.gz \
 && echo 'c6b5c6b086c0df9d3ca3ff5e084c1d0ef909e6038279c71c1c3e985f576ff76a  nginx-1.28.0.tar.gz' | sha256sum -c - \
 && tar xzf nginx-1.28.0.tar.gz \
 && cd nginx-1.28.0 \
 && ./configure --prefix=/usr/local/nginx --with-threads --with-http_ssl_module \
      --with-http_stub_status_module --with-compat --add-dynamic-module=/build/modules \
      --with-cc-opt='-O2 -Werror' \
 && make -j4 && make install

FROM alpine:3.22@sha256:49340b346798875b5592e5d420241f2f9cfba5f47e62ebb1446a1b34734e898f
RUN apk add --no-cache libpq cjson openssl pcre2 zlib jemalloc jq \
 && addgroup -S blackout && adduser -S -G blackout blackout
COPY --from=native /usr/local/nginx /usr/local/nginx
COPY --from=native /build/nginx-1.28.0/objs/ngx_http_blackout_module.so /usr/local/nginx/modules/
COPY --from=frontend /frontend/dist /srv/blackout
COPY nginx/ /usr/local/nginx/conf/
COPY scripts/start-nginx.sh /usr/local/bin/start-blackout
RUN chmod +x /usr/local/bin/start-blackout
ENV LD_PRELOAD=/usr/lib/libjemalloc.so.2
ENV MALLOC_CONF=narenas:2,dirty_decay_ms:1000,muzzy_decay_ms:1000

EXPOSE 8080
STOPSIGNAL SIGQUIT
ENTRYPOINT ["/usr/local/bin/start-blackout"]
