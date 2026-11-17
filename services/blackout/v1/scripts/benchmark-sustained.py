#!/usr/bin/env python3
"""Full checker subprocesses with a strict end-to-end five-second acceptance gate.
Run on a separate Linux load VM; all ramp-up and failed requests remain in results.
"""
import argparse
import concurrent.futures
import hashlib
import json
import pathlib
import subprocess
import sys
import threading
import time

p = argparse.ArgumentParser(description=__doc__)
p.add_argument('host')
p.add_argument('--checker', type=pathlib.Path, default=pathlib.Path('/checker/checker.py'))
p.add_argument('--workers', type=int, default=100)
p.add_argument('--rounds', type=int, default=10)
p.add_argument('--duration', type=float, default=0)
p.add_argument('--ramp-up', type=float, default=10)
p.add_argument('--watchdog', type=float, default=5.2)
p.add_argument('--report', type=pathlib.Path, required=True)
a = p.parse_args()
assert a.workers > 0 and a.rounds > 0 and a.duration >= 0 and a.ramp_up >= 0
lock = threading.Lock()
active = peak = 0
rows = []
mono, wall = time.monotonic(), time.time()
end = mono + a.ramp_up + a.duration

def worker(index):
    global active, peak
    time.sleep(a.ramp_up * index / a.workers)
    count = 0
    while (time.monotonic() < end if a.duration else count < a.rounds):
        started = time.monotonic()
        with lock:
            active += 1
            peak = max(peak, active)
        try:
            r = subprocess.run([sys.executable, str(a.checker), 'check', a.host],
                               cwd=a.checker.parent, capture_output=True, timeout=a.watchdog)
            code = r.returncode
            error = (r.stdout + r.stderr).decode(errors='replace')[-1200:] if code != 101 else ''
        except subprocess.TimeoutExpired:
            code, error = -1, 'External subprocess watchdog'
        finally:
            elapsed = time.monotonic() - started
            with lock:
                active -= 1
        row = {'worker': index, 'sequence': count, 'started_seconds': round(started-mono, 3),
               'seconds': round(elapsed, 4), 'code': code, 'error': error}
        with lock:
            rows.append(row)
        count += 1

with concurrent.futures.ThreadPoolExecutor(max_workers=a.workers) as pool:
    list(pool.map(worker, range(a.workers)))
elapsed = time.monotonic()-mono
clock_gap = abs((time.time()-wall)-elapsed)
ordered = sorted(r['seconds'] for r in rows)
failed = sum(r['code'] != 101 for r in rows)
slow = sum(r['seconds'] >= 5 for r in rows)
digest = hashlib.sha256()
for f in sorted(a.checker.parent.rglob('*.py')):
    rel = f.relative_to(a.checker.parent)
    if any(x.startswith('.') or x == '__pycache__' for x in rel.parts):
        continue
    digest.update(str(rel).encode()); digest.update(f.read_bytes())
result = {'host':a.host, 'workers':a.workers, 'rounds':a.rounds, 'duration':a.duration,
          'ramp_up':a.ramp_up, 'watchdog':a.watchdog, 'peak_processes':peak,
          'platform':sys.platform, 'python':sys.version.split()[0], 'checker_sha256':digest.hexdigest(),
          'started_unix':wall, 'wall_seconds':round(elapsed,3), 'clock_gap_seconds':round(clock_gap,3),
          'total':len(rows), 'ok':len(rows)-failed, 'failed':failed, 'over_budget':slow,
          'p50':ordered[len(ordered)//2], 'p95':ordered[min(len(ordered)-1,int(len(ordered)*.95))],
          'max':max(ordered), 'success':not failed and not slow and clock_gap<.5 and peak==a.workers,
          'rows':rows}
a.report.parent.mkdir(parents=True, exist_ok=True)
a.report.write_text(json.dumps(result, indent=2)+'\n')
print(json.dumps({k:v for k,v in result.items() if k!='rows'}), flush=True)
raise SystemExit(0 if result['success'] else 1)
