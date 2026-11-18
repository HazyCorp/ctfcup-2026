#include "blackout_native.h"
#include <ctype.h>

PG_FUNCTION_INFO_V1(blackout_route);

static bool str_eq(const char *a, const char *b)
{
    return a && b && !strcmp(a, b);
}

static bool prefix(const char *value, const char *start)
{
    return !strncmp(value, start, strlen(start));
}

/* Preserve the route grammar; UUID syntax itself is validated by PostgreSQL.
 * Literal segments need no regular-expression engine on every HTTP request. */
static bool object_path(const char *path, const char *base, const char *suffix)
{
    size_t length;
    if (!prefix(path, base))
        return false;
    path += strlen(base);
    length = strspn(path, "0123456789abcdef-");
    return length && !strcmp(path + length, suffix);
}

static char *session_token(const char *cookie)
{
    const char *p = cookie;
    if (!p)
        return NULL;
    while (*p) {
        size_t len;
        while (*p == ' ')
            p++;
        if (prefix(p, "BLACKOUT_SESSION=")) {
            const char *value = p + 17;
            len = strspn(value, "0123456789abcdef");
            if (len == 64 && (value[len] == 0 || value[len] == ';'))
                return pnstrdup(value, 64);
        }
        p = strchr(p, ';');
        if (!p)
            break;
        p++;
    }
    return NULL;
}

/* Common UUID header format can be safely bound before authentication. Other
 * forms follow the original member() path after the session/CSRF guards. */
static char *canonical_organization(Jsonb *headers)
{
    char *id = bo_text(headers, "x-organization-id");
    size_t i;
    if (!id || strlen(id) != 36)
        return NULL;
    for (i = 0; i < 36; i++) {
        if (i == 8 || i == 13 || i == 18 || i == 23) {
            if (id[i] != '-')
                return NULL;
        } else if (!isxdigit((unsigned char)id[i])) {
            return NULL;
        }
    }
    return id;
}

static Jsonb *lookup_session(Jsonb *headers, Jsonb **member, bool touch)
{
    char *token = session_token(bo_text(headers, "cookie"));
    char *organization = canonical_organization(headers);
    Oid types[] = {TEXTOID, TEXTOID};
    Datum values[2];
    char nulls[] = {' ', organization ? ' ' : 'n'};
    Jsonb *context, *session;
    if (!token)
        return NULL;
    values[0] = CStringGetTextDatum(token);
    values[1] = organization ? CStringGetTextDatum(organization) : 0;
    context = bo_query("SELECT jsonb_build_object('session',jsonb_build_object("
                       "'id',s.id,'csrf',s.csrf,'user_id',CASE WHEN u.enabled THEN u.id END,"
                       "'must_change_password',u.enabled AND u.must_change_password,"
                       "'touch',s.last_access_at<now()-interval '1 minute'),"
                       "'member',CASE WHEN u.enabled AND ms.enabled THEN to_jsonb(ms) END) "
                       "FROM portal.sessions s LEFT JOIN portal.users u ON u.id=s.user_id "
                       "LEFT JOIN portal.memberships ms ON ms.user_id=s.user_id "
                       "AND ms.organization_id=$2::uuid "
                       "WHERE s.token_hash=portal.hash($1) AND s.expires_at>now()",
                       2, types, values, nulls);
    session = bo_object(context, "session");
    *member = bo_object(context, "member");
    if (touch && bo_bool(session, "touch")) {
        values[0] = CStringGetTextDatum(bo_text(session, "id"));
        bo_query("UPDATE portal.sessions SET last_access_at=now() WHERE id=$1::uuid "
                 "AND last_access_at<now()-interval '1 minute'",
                 1, types, values, NULL);
    }
    return session;
}

static char *setting(const char *key)
{
    Oid types[] = {TEXTOID};
    Datum values[] = {CStringGetTextDatum(key)};
    return bo_text(
        bo_query("SELECT jsonb_build_object('value',value) FROM portal.settings WHERE key=$1", 1,
                 types, values, NULL),
        "value");
}

static void session_guard(Jsonb *headers, Jsonb *session, const char *path, const char *method)
{
    if (!str_eq(method, "GET") && !str_eq(method, "HEAD")) {
        char *origin = bo_text(headers, "origin");
        if (origin && !str_eq(origin, setting("public_base_url")))
            bo_fail(403, "invalid_origin", NULL);
        if (!str_eq(path, "/oauth2/token") && !str_eq(path, "/oauth2/revoke") &&
            !str_eq(path, "/api/integration/telemetry") &&
            (!session || !str_eq(bo_text(session, "csrf"), bo_text(headers, "x-csrf-token"))))
            bo_fail(403, "invalid_csrf", NULL);
    }
    if (bo_bool(session, "must_change_password") && !str_eq(path, "/api/me") &&
        !str_eq(path, "/api/auth/csrf") && !str_eq(path, "/api/auth/password") &&
        !str_eq(path, "/api/auth/logout") && !str_eq(path, "/api/sessions") &&
        !str_eq(path, "/oauth2/authorize"))
        bo_fail(403, "password_change_required", NULL);
}

#define HANDLER(name) bo_handler("gateway_" #name, req, session, member)

static Jsonb *document_request(Jsonb *req, Jsonb *session, Jsonb *member, const char *path)
{
    const char *names[] = {"assets",   "incidents",       "workorders", "switching",
                           "topology", "planned-outages", "shifts"};
    const char *kinds[] = {"asset",    "incident",       "workorder", "switching",
                           "topology", "planned_outage", "shift"};
    char *parts, *id, *action = NULL;
    Jsonb *fields;
    int i;
    if (!prefix(path, "/api/"))
        bo_fail(404, "not_found", NULL);
    parts = pstrdup(path + 5);
    id = strchr(parts, '/');
    if (id) {
        *id++ = 0;
        action = strchr(id, '/');
        if (action)
            *action++ = 0;
        if (!*id || strspn(id, "0123456789abcdef-") != strlen(id))
            bo_fail(404, "not_found", NULL);
        if (action && !str_eq(action, "actions") && !str_eq(action, "approve") &&
            !str_eq(action, "publish") && !str_eq(action, "accept") && !str_eq(action, "impact"))
            bo_fail(404, "not_found", NULL);
    }
    for (i = 0; i < 7; i++)
        if (str_eq(parts, names[i]))
            break;
    if (i == 7)
        bo_fail(404, "not_found", NULL);
    /* The segment checks restrict every interpolated field to internal names or
     * hex UUID characters. User body fields never select a handler or actor. */
    fields = DatumGetJsonbP(DirectFunctionCall1(
        jsonb_in, CStringGetDatum(psprintf("{\"_kind\":\"%s\",\"_id\":\"%s\",\"_action\":\"%s\"}",
                                           kinds[i], id ? id : "", action ? action : ""))));
    req = DatumGetJsonbP(
        DirectFunctionCall2(jsonb_concat, JsonbPGetDatum(req), JsonbPGetDatum(fields)));
    return HANDLER(document);
}

Datum blackout_route(PG_FUNCTION_ARGS)
{
    Jsonb *req = PG_GETARG_JSONB_P(0), *headers = bo_object(req, "headers");
    Jsonb *session = NULL, *member = NULL, *result;
    char *path = bo_text(req, "path"), *method = bo_text(req, "method"), *uid, *oid;
    Oid types[] = {TEXTOID, TEXTOID};
    Datum values[2];
    char nulls[] = {' ', ' '};
    if (!path || !method)
        bo_fail(400, "invalid_input", NULL);

    if (str_eq(path, "/health/ready") && str_eq(method, "GET"))
        PG_RETURN_JSONB_P(bo_query("SELECT portal.readiness()", 0, NULL, NULL, NULL));
    if (str_eq(path, "/internal/metrics") && str_eq(method, "GET")) {
        char *secret = setting("metrics_token");
        if (!secret || !str_eq(bo_text(headers, "authorization"), psprintf("Bearer %s", secret)))
            bo_fail(401, "unauthorized", NULL);
        PG_RETURN_JSONB_P(HANDLER(metrics));
    }

    /* Issuance and credential changes lock the account before the session row. */
    session = lookup_session(headers, &member, !prefix(path, "/oauth2/") &&
                             !prefix(path, "/api/auth/") && !prefix(path, "/api/oidc/clients"));
    session_guard(headers, session, path, method);
    uid = bo_text(session, "user_id");
    if (prefix(path, "/oauth2/") || prefix(path, "/.well-known/") || str_eq(path, "/userinfo"))
        PG_RETURN_JSONB_P(HANDLER(oauth));
    if (str_eq(path, "/api/integration/assets") && str_eq(method, "GET"))
        PG_RETURN_JSONB_P(HANDLER(integration_assets));
    if (str_eq(path, "/api/integration/telemetry") && str_eq(method, "POST"))
        PG_RETURN_JSONB_P(HANDLER(integration_telemetry));
    if (prefix(path, "/api/auth/") || str_eq(path, "/api/me") || str_eq(path, "/api/sessions") ||
        prefix(path, "/api/sessions/") || object_path(path, "/api/members/", "/reset"))
        PG_RETURN_JSONB_P(HANDLER(auth));
    if (!uid)
        bo_fail(401, "unauthorized", NULL);
    if (str_eq(path, "/api/diagnostics") && str_eq(method, "GET"))
        PG_RETURN_JSONB_P(bo_query("SELECT portal.diagnostics()", 0, NULL, NULL, NULL));

    oid = bo_text(headers, "x-organization-id");
    values[0] = CStringGetTextDatum(uid);
    values[1] = oid ? CStringGetTextDatum(oid) : 0;
    if (!oid)
        nulls[1] = 'n';
    if (!member)
        member = bo_query("SELECT portal.member($1::uuid,$2::uuid)", 2, types, values, nulls);
    if (str_eq(path, "/api/restoration") || prefix(path, "/api/restoration/"))
        result = HANDLER(restoration);
    else if (str_eq(path, "/api/districts"))
        result = HANDLER(districts);
    else if (str_eq(path, "/api/members") || object_path(path, "/api/members/", ""))
        result = HANDLER(members);
    else if (str_eq(path, "/api/oidc/clients") || prefix(path, "/api/oidc/clients/"))
        result = HANDLER(clients);
    else if (str_eq(path, "/api/files") || object_path(path, "/api/files/", "/content"))
        result = HANDLER(files);
    else if (str_eq(path, "/api/telemetry") || str_eq(path, "/api/telemetry/sources"))
        result = HANDLER(telemetry);
    else if (object_path(path, "/api/assets/", "/measurements") && str_eq(method, "GET"))
        result = HANDLER(measurements);
    else if (str_eq(path, "/api/audit") && str_eq(method, "GET"))
        result = HANDLER(audit);
    else if (str_eq(path, "/api/events") && str_eq(method, "GET"))
        result = HANDLER(events);
    else if (str_eq(path, "/api/failed-messages") && str_eq(method, "GET"))
        result = HANDLER(failed_messages);
    else if (object_path(path, "/api/failed-messages/", "/replay") && str_eq(method, "POST"))
        result = HANDLER(replay);
    else if (str_eq(path, "/api/assets/export") && str_eq(method, "GET"))
        result = HANDLER(export);
    else
        result = document_request(req, session, member, path);
    if (!result)
        elog(ERROR, "blackout handler returned no response");
    PG_RETURN_JSONB_P(result);
}
