#include <ngx_http.h>
#include "blackout_db.h"

enum { JOBS, WAL, MAINTENANCE, POOL_COUNT };

typedef struct {
    ngx_str_t dsn;
    ngx_thread_pool_t *pools[POOL_COUNT];
} jobs_conf;

typedef struct {
    const char *dsn;
    int ok;
    int kind;
    blackout_wal wal;
    uint64_t observation;
    ngx_uint_t failures;
    ngx_msec_t first_failure_at;
    ngx_msec_t last_report_at;
} jobs_task;

static ngx_event_t jobs_timers[POOL_COUNT];
static ngx_thread_task_t *jobs_threads[POOL_COUNT];
static jobs_conf *jobs_config;
static ngx_int_t jobs_init(ngx_cycle_t *cycle);
static void jobs_exit(ngx_cycle_t *cycle);

void blackout_wal_wakeup(void)
{
    ngx_event_t *timer = &jobs_timers[WAL];
    if (timer->timer_set && (ngx_msec_int_t)(timer->timer.key - ngx_current_msec) > 2) {
        ngx_del_timer(timer);
        ngx_add_timer(timer, 1);
    }
}

static void *jobs_create(ngx_conf_t *cf)
{
    return ngx_pcalloc(cf->pool, sizeof(jobs_conf));
}

static char *jobs_enable(ngx_conf_t *cf, ngx_command_t *cmd, void *conf)
{
    jobs_conf *c = conf;
    ngx_str_t *v = cf->args->elts, jobs = ngx_string("blackout_jobs"),
              flush = ngx_string("blackout_flush"),
              maintenance = ngx_string("blackout_maintenance");
    (void)cmd;
    c->dsn = v[1];
    c->pools[JOBS] = ngx_thread_pool_add(cf, &jobs);
    c->pools[WAL] = ngx_thread_pool_add(cf, &flush);
    c->pools[MAINTENANCE] = ngx_thread_pool_add(cf, &maintenance);

    return c->pools[JOBS] && c->pools[WAL] && c->pools[MAINTENANCE] ? NGX_CONF_OK : NGX_CONF_ERROR;
}

static ngx_command_t jobs_commands[] = {{ngx_string("blackout_jobs_database"),
                                         NGX_HTTP_MAIN_CONF | NGX_CONF_TAKE1, jobs_enable,
                                         NGX_HTTP_MAIN_CONF_OFFSET, 0, NULL},
                                        ngx_null_command};
static ngx_http_module_t jobs_context = {NULL, NULL, jobs_create, NULL, NULL, NULL, NULL, NULL};
ngx_module_t ngx_http_blackout_jobs_module = {
    NGX_MODULE_V1, &jobs_context, jobs_commands, NGX_HTTP_MODULE, NULL, NULL,
    jobs_init,     NULL,          NULL,          jobs_exit,       NULL, NGX_MODULE_V1_PADDING};

static void jobs_work(void *data, ngx_log_t *log)
{
    jobs_task *t = data;
    static const char *queries[] = {"CALL portal.tick()", "CALL portal.wal_probe()",
                                    "CALL portal.maintain()"};
    PGresult *result = blackout_query(t->dsn, queries[t->kind], 0, NULL);
    (void)log;
    t->ok = result && PQresultStatus(result) == PGRES_COMMAND_OK;
    if (t->kind == WAL) {
        int metadata = blackout_wal_read(&t->wal);
        t->ok = t->ok && metadata;
    }
    PQclear(result);
}

static void jobs_log_result(jobs_task *t, ngx_log_t *log)
{
    static const char *names[] = {"tick", "WAL probe", "maintenance"};
    ngx_msec_t now = ngx_current_msec;
    ngx_uint_t level;

    if (!t->ok && ++t->failures == 1) {
        t->first_failure_at = t->last_report_at = now;
        ngx_log_error(NGX_LOG_ERR, log, 0, "blackout %s failed", names[t->kind]);
        return;
    }

    if (t->failures == 0 || now - t->last_report_at < 60000)
        return;

    level = t->ok ? NGX_LOG_WARN : NGX_LOG_ERR;
    ngx_log_error(level, log, 0,
                  "blackout %s: %ui failed attempts, first error %M ms ago, latest attempt %s",
                  names[t->kind], t->failures, now - t->first_failure_at,
                  t->ok ? "succeeded" : "failed");
    t->last_report_at = now;
    if (t->ok)
        t->failures = 0;
}

static void jobs_done(ngx_event_t *event)
{
    jobs_task *t = event->data;
    if (event->timedout) {
        event->timedout = 0;
        ngx_add_timer(event, 15000);
        return;
    }

    if (event->timer_set)
        ngx_del_timer(event);

    if (t->kind == WAL)
        blackout_wal_publish(&t->wal, t->ok, t->observation);

    jobs_log_result(t, event->log);

    if ((!ngx_exiting && !ngx_quit && !ngx_terminate) || (t->kind == WAL && blackout_wal_pending()))
        ngx_add_timer(&jobs_timers[t->kind],
                      !t->ok ? 100
                             : (t->kind == WAL ? (blackout_wal_pending() ? 2 : 100)
                                               : (t->kind == MAINTENANCE ? 1000 : 10)));
}

static void jobs_run(ngx_event_t *event)
{
    jobs_task *t = event->data;
    if ((ngx_exiting || ngx_quit || ngx_terminate) && (t->kind != WAL || !blackout_wal_pending()))
        return;

    if (t->kind == WAL)
        t->observation = blackout_wal_begin_probe();
    if (ngx_thread_task_post(jobs_config->pools[t->kind], jobs_threads[t->kind]) != NGX_OK)
        ngx_add_timer(event, 1000);
    else
        ngx_add_timer(&jobs_threads[t->kind]->event, 15000);
}

static ngx_int_t jobs_init(ngx_cycle_t *cycle)
{
    jobs_task *t;
    int i;
    if (ngx_process != NGX_PROCESS_WORKER)
        return NGX_OK;

    jobs_config = ngx_http_cycle_get_module_main_conf(cycle, ngx_http_blackout_jobs_module);
    if (!jobs_config || !jobs_config->dsn.len)
        return NGX_OK;

    for (i = 0; i < POOL_COUNT; i++) {
        jobs_threads[i] = ngx_thread_task_alloc(cycle->pool, sizeof(jobs_task));
        if (!jobs_threads[i])
            return NGX_ERROR;

        t = jobs_threads[i]->ctx;
        t->dsn = (char *)jobs_config->dsn.data;
        t->kind = i;
        jobs_threads[i]->handler = jobs_work;
        jobs_threads[i]->event.handler = jobs_done;
        jobs_threads[i]->event.data = t;
        jobs_threads[i]->event.log = cycle->log;
        ngx_memzero(&jobs_timers[i], sizeof(jobs_timers[i]));
        jobs_timers[i].handler = jobs_run;
        jobs_timers[i].data = t;
        jobs_timers[i].log = cycle->log;
        jobs_timers[i].cancelable = 1;
        ngx_add_timer(&jobs_timers[i], 1);
    }

    return NGX_OK;
}

static void jobs_exit(ngx_cycle_t *cycle)
{
    int i;
    (void)cycle;
    for (i = 0; i < POOL_COUNT; i++)
        if (jobs_timers[i].timer_set)
            ngx_del_timer(&jobs_timers[i]);
}
