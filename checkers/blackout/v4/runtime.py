
import csv
import signal
import os
import time

from outcomes import Failure

ACTION_TIMEOUT = 50
CHECK_TIMEOUT = 50


def remaining_check_time():
    try:
        with open("/proc/self/stat") as stream:
            ticks = int(stream.read().rsplit(")", 1)[1].split()[19])
        age = time.clock_gettime(time.CLOCK_BOOTTIME) - ticks / os.sysconf("SC_CLK_TCK")
    except (OSError, ValueError, IndexError, AttributeError):
        return CHECK_TIMEOUT - 0.4

    return max(0.001, CHECK_TIMEOUT - 0.05 - max(0, age))


def arm_check_deadline():
    def expired(signum, frame):
        os.write(1, b"CHECK exceeded its 50-second budget\n")
        os._exit(104)

    signal.signal(signal.SIGALRM, expired)
    signal.setitimer(signal.ITIMER_REAL, remaining_check_time())


def guarded(operation, *, check=False):
    from gornilo import Verdict

    if check:
        if signal.getitimer(signal.ITIMER_REAL)[0] == 0:
            arm_check_deadline()
        try:
            return operation()
        except Failure as error:
            raise Verdict(error.code, error.message)
        except (KeyError, IndexError, TypeError, ValueError, UnicodeError, csv.Error):
            raise Verdict.MUMBLE("Unexpected response structure")
        finally:
            signal.setitimer(signal.ITIMER_REAL, 0)

    def timeout(signum, frame):
        raise Verdict.DOWN("Checker action exceeded 50 seconds")

    previous = signal.signal(signal.SIGALRM, timeout)
    signal.setitimer(signal.ITIMER_REAL, ACTION_TIMEOUT)

    try:
        return operation()
    except Failure as error:
        raise Verdict(error.code, error.message)
    except (KeyError, IndexError, TypeError, ValueError, UnicodeError, csv.Error):
        raise Verdict.MUMBLE("Unexpected response structure")
    finally:
        signal.setitimer(signal.ITIMER_REAL, 0)
        signal.signal(signal.SIGALRM, previous)
