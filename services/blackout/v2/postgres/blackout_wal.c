#include "blackout_native.h"
#include "access/parallel.h"
#include "access/xact.h"
#include "access/xlog.h"
#include "libpq/libpq.h"
#include "tcop/dest.h"
#include "tcop/tcopprot.h"
#include "utils/timestamp.h"

PG_FUNCTION_INFO_V1(blackout_wal_probe);

static void commit_position(XactEvent event, void *arg)
{
    static const char name[] = "blackout.wal";
    char message[96];
    int size;
    (void)arg;

    /* Parallel workers forward messages to their leader, not a libpq client.
     * Their queue does not accept ParameterStatus; only the leader may report
     * the completed transaction's durability cursor. */
    if (event != XACT_EVENT_COMMIT || IsParallelWorker() || whereToSendOutput != DestRemote)
        return;

    /* XACT_EVENT_COMMIT runs after RecordTransactionCommit, including its WAL
     * commit record. Report before ReadyForQuery, so PQexec cannot return first.
     * The global insert position also covers committed data observed by reads.
     * Fixed stack storage keeps this post-commit callback allocation-free. */
    memcpy(message, name, sizeof(name));
    size = snprintf(message + sizeof(name), sizeof(message) - sizeof(name), "%llx:%llx:%llx",
                    (unsigned long long)PgStartTime, (unsigned long long)GetXLogInsertRecPtr(),
                    (unsigned long long)GetFlushRecPtr(NULL));
    pq_putmessage('S', message, sizeof(name) + size + 1);
}

void blackout_wal_init(void)
{
    RegisterXactCallback(commit_position, NULL);
}

Datum blackout_wal_probe(PG_FUNCTION_ARGS)
{
    /* Loading this entrypoint installs the commit callback even on an idle
     * control connection. No table scan, write, or new WAL record is needed. */
    PG_RETURN_VOID();
}
