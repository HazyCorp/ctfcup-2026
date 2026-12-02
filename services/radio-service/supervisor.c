/* Minimal PID-1 wrapper for the v3/v4 internal services.
 *
 * The exploit ROPs crash the service process (SIGSEGV after exfil). With the
 * service itself as PID 1, Docker's restart policy kicks in with an exponential
 * backoff (100 ms .. 60 s), so under load the service stays down for tens of
 * seconds. As PID 1 this wrapper never dies: it respawns /app/service within
 * ~25 ms, so recovery is ~10-15 ms instead of 30-60 s.
 *
 * Build (matches the shipped binary in bin/):
 *     gcc -O2 -static -s -o supervisor supervisor.c
 */
#include <errno.h>
#include <signal.h>
#include <stdlib.h>
#include <time.h>
#include <unistd.h>
#include <sys/wait.h>

static void msleep(long ms) {
    struct timespec t = { ms / 1000, (ms % 1000) * 1000000L };
    while (nanosleep(&t, &t) == -1 && errno == EINTR) {}
}

int main(void) {
    const char *path = "/app/service";
    char *argv[] = { (char *)path, NULL };
    for (;;) {
        pid_t p = fork();
        if (p == 0) {
            execv(path, argv);
            _exit(127);
        }
        if (p < 0) {
            msleep(200);
            continue;
        }
        int st;
        for (;;) {
            pid_t r = waitpid(p, &st, 0);
            if (r == p) break;
            if (r == -1 && errno == EINTR) continue;
            break;
        }
        msleep(25);   /* instant respawn; no docker restart backoff */
    }
}
