#ifndef BLACKOUT_DURABILITY_H
#define BLACKOUT_DURABILITY_H
#include <stdint.h>

typedef struct {
    uint64_t connection, server, inserted, flushed;
} blackout_wal;

/* All cursor/counter operations run on the nginx event loop. */
uint64_t blackout_wal_acquire(void);
void blackout_wal_release(void);
int blackout_wal_pending(void);
void blackout_wal_wakeup(void);
uint64_t blackout_wal_begin_probe(void);
uint64_t blackout_wal_last_probe(void);
void blackout_wal_publish(const blackout_wal *wal, int ok, uint64_t probe);
int blackout_wal_ready(uint64_t generation, const blackout_wal *wal, uint64_t after_probe);
#endif
