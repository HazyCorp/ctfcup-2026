import { useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { ApiError, useApi } from '../../api';
import { root } from './queries';
import { type Row } from './types';

export function useOperation() {
  const { api, organizationId } = useApi();
  const query = useQueryClient();

  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>();
  const busy = useRef(false);
  const last = useRef<{ signature: string; id: string } | null>(null);

  async function run(path: string, body: Row, method = 'POST'): Promise<Row | undefined> {
    if (busy.current) return;

    busy.current = true;
    setPending(true);
    setError(undefined);

    const signature = JSON.stringify({ path, body, method });

    // Reuse the key when retrying an ambiguous network failure. A changed form
    // is a new command; a successful submit clears the retry slot.
    if (last.current?.signature !== signature)
      last.current = { signature, id: crypto.randomUUID() };

    try {
      const result = await api<Row>(root + path, {
        method,
        body: JSON.stringify({ ...body, command_id: last.current.id }),
      });

      last.current = null;
      await Promise.all([
        query.invalidateQueries({ queryKey: ['restoration', organizationId] }),
        query.invalidateQueries({ predicate: ({ queryKey }) => queryKey[0] === organizationId &&
          typeof queryKey[1] === 'string' && queryKey[1].startsWith('restoration/') }),
      ]);

      return result;
    } catch (e) {
      setError(
        e instanceof ApiError && e.code === 'version_conflict'
          ? new Error(
              'Запись уже изменилась. Закройте форму, обновите данные и повторите действие.',
            )
          : e,
      );
    } finally {
      busy.current = false;
      setPending(false);
    }
  }

  return { run, pending, error, clear: () => setError(undefined) };
}
