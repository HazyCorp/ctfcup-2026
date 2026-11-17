"""CHECK uses the same scenarios without importing unused Gornilo test machinery."""

import csv
import signal

from outcomes import Failure
from scenarios import run_all


def main(host):
    try:
        run_all(host)
        return 101
    except Failure as error:
        print(error.message, flush=True)
        return error.code
    except (KeyError, IndexError, TypeError, ValueError, UnicodeError, csv.Error):
        print("Unexpected response structure", flush=True)
        return 103
    except Exception:
        print("Internal checker error", flush=True)
        return 110
    finally:
        signal.setitimer(signal.ITIMER_REAL, 0)
