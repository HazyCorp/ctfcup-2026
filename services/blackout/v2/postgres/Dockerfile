FROM postgres:17-alpine@sha256:a77aa70e641402a21411b92b721c58d10f23b50ae5fdd2333efd22d166e1e5f7 AS build
RUN apk add --no-cache build-base libsodium-dev openssl-dev krb5-dev
COPY *.c *.h /build/
RUN cc -std=c11 -D_GNU_SOURCE -O2 -fPIC -shared -Wall -Wextra -Werror \
      -Wno-unused-parameter -I"$(pg_config --includedir-server)" \
      /build/*.c -lsodium -o /build/blackout_crypto.so

FROM postgres:17-alpine@sha256:a77aa70e641402a21411b92b721c58d10f23b50ae5fdd2333efd22d166e1e5f7
RUN apk add --no-cache libsodium jemalloc
ENV LD_PRELOAD=/usr/lib/libjemalloc.so.2
ENV MALLOC_CONF=narenas:1,dirty_decay_ms:1000,muzzy_decay_ms:1000
ENV PGPASSFILE=/run/blackout-admin/pgpass
COPY --from=build /build/blackout_crypto.so /usr/local/lib/postgresql/blackout_crypto.so
COPY pg_hba.conf /etc/blackout/pg_hba.conf
COPY --chmod=755 start-postgres.sh /usr/local/bin/start-blackout-postgres
ENTRYPOINT ["/usr/local/bin/start-blackout-postgres"]
CMD ["postgres"]
