#include "blackout_durability.h"

static blackout_wal durable;
static uint64_t generation;
static uint64_t issued_probe, completed_probe;
static unsigned int pending;

uint64_t blackout_wal_acquire(void)
{
    pending++;
    blackout_wal_wakeup();
    return generation;
}

void blackout_wal_release(void)
{
    pending--;
}

int blackout_wal_pending(void)
{
    return pending != 0;
}

uint64_t blackout_wal_begin_probe(void)
{
    return ++issued_probe;
}

uint64_t blackout_wal_last_probe(void)
{
    return issued_probe;
}

void blackout_wal_publish(const blackout_wal *wal, int ok, uint64_t probe)
{
    /* Only the serial control connection publishes this cursor. A reconnect
     * invalidates pending requests, even after recovery within the same
     * postmaster. Never trust an old insert LSN after WAL positions are reused. */
    if (wal->connection != durable.connection ||
        (ok && (wal->server != durable.server || wal->flushed < durable.flushed))) {
        generation++;
        durable.flushed = 0;
        durable.server = 0;
        durable.connection = wal->connection;
        completed_probe = 0;
    }
    if (ok) {
        durable.server = wal->server;
        durable.flushed = wal->flushed;
        completed_probe = probe;
    }
}

int blackout_wal_ready(uint64_t expected, const blackout_wal *wal, uint64_t after_probe)
{
    /* The request's own post-commit observation is definitive, even if a
     * control connection subsequently reconnects. No shared cursor is advanced. */
    if (wal->flushed >= wal->inserted)
        return 1;
    if (!expected || expected != generation || wal->server != durable.server)
        return -1;
    /* A probe must have started after this SQL completion was delivered. An
     * old control response queued before recovery cannot confirm a newly reused
     * WAL position, even if event-loop completions arrive out of order. */
    return completed_probe > after_probe && durable.flushed >= wal->inserted;
}
