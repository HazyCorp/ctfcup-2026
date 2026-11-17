import { useEffect, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';

export function LiveUpdates({ organization }: { organization: string }) {
  const query = useQueryClient();

  const [connected, setConnected] = useState(false);

  useEffect(() => {
    if (!organization) return;

    let active = true,
      failures = 0,
      timer: ReturnType<typeof setTimeout> | undefined;
    const abort = new AbortController();
    const pause = (ms: number) =>
      new Promise<void>((resolve) => {
        const onAbort = () => {
          clearTimeout(timer);
          resolve();
        };

        timer = setTimeout(() => {
          abort.signal.removeEventListener('abort', onAbort);
          resolve();
        }, ms);
        abort.signal.addEventListener('abort', onAbort, { once: true });
      });

    async function listen() {
      while (active) {
        let failed = false;

        try {
          const response = await fetch('/api/events', {
            headers: { 'X-Organization-Id': organization },
            credentials: 'same-origin',
            signal: abort.signal,
          });

          if (!response.ok || !response.body) {
            if (response.status === 401 || response.status === 403)
              await query.invalidateQueries({ queryKey: ['me'] });

            throw new Error('Connection unavailable');
          }

          setConnected(true);
          failures = 0;
          await query.invalidateQueries({ queryKey: ['me'] });
          await query.invalidateQueries({
            predicate: (q) =>
              q.queryKey[0] === organization ||
              (q.queryKey[0] === 'restoration' && q.queryKey[1] === organization),
          });

          const reader = response.body.getReader();

          try {
            while (active) {
              const { done, value } = await reader.read();

              if (done) break;
              if (value?.length)
                await query.invalidateQueries({
                  predicate: (q) =>
                    q.queryKey[0] === organization ||
                    (q.queryKey[0] === 'restoration' && q.queryKey[1] === organization),
                });
            }
          } finally {
            reader.releaseLock();
          }
        } catch {
          failed = true;
        }

        if (active) {
          if (failed) {
            setConnected(false);
            failures++;
          }

          // the server closes each bounded stream after a minute or so. reconnect right away;
          // save exponential backoff for actual network or auth errors.
          await pause(failed ? Math.min(5000, 500 * 2 ** Math.min(failures - 1, 4)) : 100);
        }
      }
    }

    void listen();

    return () => {
      active = false;
      clearTimeout(timer);
      abort.abort();
    };
  }, [organization, query]);

  return (
    <span className="connection" style={!connected ? { color: '#915c13' } : {}}>
      {connected ? '● Онлайн' : '◌ Обновление по запросу'}
    </span>
  );
}
