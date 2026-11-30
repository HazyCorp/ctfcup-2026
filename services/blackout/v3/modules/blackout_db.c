#include "blackout_db.h"
#include <cJSON.h>
#include <openssl/pem.h>
#include <openssl/evp.h>
#include <pthread.h>
#include <poll.h>

typedef struct {
    PGconn *conn;
    char *dsn;
    char *statement;
    uint64_t generation;
} blackout_connection;

static pthread_key_t connection_key;
static pthread_once_t connection_once = PTHREAD_ONCE_INIT;

static void connection_free(void *p)
{
    blackout_connection *c = p;

    if (c) {
        PQfinish(c->conn);
        free(c->dsn);
        free(c->statement);
        free(c);
    }
}

static void connection_init(void)
{
    (void)pthread_key_create(&connection_key, connection_free);
}

static int connection_alive(PGconn *conn)
{
    struct pollfd socket;
    if (!conn || PQstatus(conn) != CONNECTION_OK)
        return 0;

    /* Every previous command reached ReadyForQuery; these connections never
     * LISTEN. Unsolicited input/HUP means the idle connection needs replacing.
     * Check before sending a new command, never retry one already sent. This
     * also repairs pool slots unused since a PostgreSQL crash. */
    socket.fd = PQsocket(conn);
    socket.events = POLLIN;
    socket.revents = 0;
    return poll(&socket, 1, 0) <= 0 || !socket.revents;
}

PGresult *blackout_query(const char *dsn, const char *sql, int count, const char *const *params)
{
    return blackout_query_checked(dsn, sql, count, params, NULL, NULL, NULL, NULL);
}

PGresult *blackout_query_checked(const char *dsn, const char *sql, int count,
                                 const char *const *params, const int *lengths, const int *formats,
                                 int (*current)(void *), void *ctx)
{
    blackout_connection *c;

    pthread_once(&connection_once, connection_init);
    c = pthread_getspecific(connection_key);
    if (!c) {
        c = calloc(1, sizeof(*c));
        if (!c)
            return NULL;

        pthread_setspecific(connection_key, c);
    }

    if (!c->dsn || strcmp(c->dsn, dsn) || !connection_alive(c->conn)) {
        PQfinish(c->conn);
        free(c->dsn);
        c->dsn = strdup(dsn);
        c->conn = PQconnectdb(dsn);
        c->generation++;
        free(c->statement);
        c->statement = NULL;
        if (!c->dsn || PQstatus(c->conn) != CONNECTION_OK)
            return NULL;
    }

    /* Each pool uses one fixed entrypoint. Avoid parsing CALL for every request. */
    if (!c->statement) {
        PGresult *prepared = PQprepare(c->conn, "blackout", sql, count, NULL);
        if (!prepared || PQresultStatus(prepared) != PGRES_COMMAND_OK)
            return prepared;
        PQclear(prepared);
        c->statement = strdup(sql);
        if (!c->statement)
            return NULL;
    }
    /* Do not replay after connection loss: the transaction may have committed. */
    if (current && !current(ctx))
        return NULL;
    if (strcmp(c->statement, sql))
        return PQexecParams(c->conn, sql, count, NULL, params, lengths, formats, 0);
    return PQexecPrepared(c->conn, "blackout", count, params, lengths, formats, 0);
}

int blackout_wal_read(blackout_wal *wal)
{
    blackout_connection *c = pthread_getspecific(connection_key);
    const char *value;
    unsigned long long server, inserted, flushed;
    char trailing;

    memset(wal, 0, sizeof(*wal));
    if (!c)
        return 0;
    wal->connection = c->generation;
    value = c->conn ? PQparameterStatus(c->conn, "blackout.wal") : NULL;
    if (!value || sscanf(value, "%llx:%llx:%llx%c", &server, &inserted, &flushed, &trailing) != 3 ||
        !server || !inserted || !flushed)
        return 0;
    wal->server = server;
    wal->inserted = inserted;
    wal->flushed = flushed;
    return 1;
}

static char *base64url(const unsigned char *data, size_t size)
{
    size_t i, n = 4 * ((size + 2) / 3);
    char *s = malloc(n + 1);

    if (!s)
        return NULL;

    EVP_EncodeBlock((unsigned char *)s, data, (int)size);
    while (n && s[n - 1] == '=')
        s[--n] = 0;
    for (i = 0; i < n; i++) {
        if (s[i] == '+')
            s[i] = '-';
        if (s[i] == '/')
            s[i] = '_';
    }

    return s;
}

/* SQL creates and authorizes claims; only nginx holds the RSA private key. */
int blackout_sign_response(char **response)
{
    cJSON *root = cJSON_Parse(*response), *body, *claims, *keys = NULL, *kid, *protected = NULL;
    char *payload = NULL, *encoded = NULL, *message = NULL, *signature = NULL, *jwt = NULL,
         *out = NULL;
    unsigned char *sig = NULL;
    FILE *file = NULL;
    EVP_PKEY *key = NULL;
    EVP_MD_CTX *ctx = NULL;
    size_t n = 0;
    int ok = 0;
    char *header = NULL, *header_json = NULL, jwks[65536];

    if (!root)
        return 0;

    body = root;
    claims = cJSON_GetObjectItemCaseSensitive(body, "_id_claims");
    if (!claims) {
        cJSON_Delete(root);

        return 1;
    }

    file = fopen("/run/blackout/jwks.json", "r");
    if (!file)
        goto done;

    n = fread(jwks, 1, sizeof(jwks) - 1, file);
    jwks[n] = 0;
    fclose(file);
    file = NULL;

    keys = cJSON_Parse(jwks);
    kid = cJSON_GetObjectItemCaseSensitive(
        cJSON_GetArrayItem(cJSON_GetObjectItemCaseSensitive(keys, "keys"), 0), "kid");
    if (!cJSON_IsString(kid))
        goto done;

    protected = cJSON_CreateObject();
    cJSON_AddStringToObject(protected, "alg", "RS256");
    cJSON_AddStringToObject(protected, "typ", "JWT");
    cJSON_AddStringToObject(protected, "kid", kid->valuestring);

    header_json = cJSON_PrintUnformatted(protected);
    if (!header_json || !(header = base64url((unsigned char *)header_json, strlen(header_json))))
        goto done;

    payload = cJSON_PrintUnformatted(claims);
    if (!payload || !(encoded = base64url((unsigned char *)payload, strlen(payload))))
        goto done;

    message = malloc(strlen(header) + strlen(encoded) + 2);
    if (!message)
        goto done;

    sprintf(message, "%s.%s", header, encoded);

    file = fopen("/run/blackout/oidc.pem", "r");
    if (!file)
        goto done;

    key = PEM_read_PrivateKey(file, NULL, NULL, NULL);
    ctx = EVP_MD_CTX_new();
    if (!key || !ctx || EVP_DigestSignInit(ctx, NULL, EVP_sha256(), NULL, key) != 1 ||
        EVP_DigestSign(ctx, NULL, &n, (unsigned char *)message, strlen(message)) != 1)
        goto done;

    sig = malloc(n);
    if (!sig || EVP_DigestSign(ctx, sig, &n, (unsigned char *)message, strlen(message)) != 1 ||
        !(signature = base64url(sig, n)))
        goto done;

    jwt = malloc(strlen(message) + strlen(signature) + 2);
    if (!jwt)
        goto done;

    sprintf(jwt, "%s.%s", message, signature);

    cJSON_DeleteItemFromObjectCaseSensitive(body, "_id_claims");
    cJSON_AddStringToObject(body, "id_token", jwt);

    out = cJSON_PrintUnformatted(root);
    if (!out)
        goto done;

    free(*response);
    *response = out;
    ok = 1;

done:
    if (file)
        fclose(file);

    EVP_PKEY_free(key);
    EVP_MD_CTX_free(ctx);

    free(payload);
    free(encoded);
    free(message);
    free(signature);
    free(jwt);
    free(sig);
    cJSON_Delete(root);

    free(header);
    free(header_json);
    cJSON_Delete(keys);
    cJSON_Delete(protected);

    return ok;
}
