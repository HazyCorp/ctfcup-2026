import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useApi } from '../api';
import { ErrorMessage, date } from '../ui';

export function Sessions() {
  const { api, refreshIdentity } = useApi();
  const query = useQueryClient();
  const sessions = useQuery({ queryKey: ['sessions'], queryFn: () => api('/api/sessions') });

  const [error, setError] = useState<unknown>();

  async function revoke(id: string) {
    try {
      await api('/api/sessions/' + id, { method: 'DELETE' });
      await Promise.all([refreshIdentity(), query.invalidateQueries()]);
    } catch (e) {
      setError(e);
    }
  }

  return (
    <section className="panel narrow" style={{ marginTop: 24 }}>
      <h2>Активные сессии</h2>
      <ErrorMessage error={error || sessions.error} />
      {sessions.isPending ? (
        <p>Загрузка…</p>
      ) : (
        <div className="timeline">
          {sessions.data?.items?.map((s: any) => (
            <article key={s.id}>
              <p>Последняя активность: {date(s.last_access_time)}</p>
              <small>Действует до {date(s.expiry_time)}</small>
              <div>
                <button className="text-button" onClick={() => revoke(s.id)}>
                  Завершить сессию
                </button>
              </div>
            </article>
          ))}
        </div>
      )}
    </section>
  );
}
