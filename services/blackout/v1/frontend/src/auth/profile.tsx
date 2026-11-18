import { OwnerRecovery } from './OwnerRecovery';
import { notifySessionChange } from '../session';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { ErrorMessage, date } from '../ui';

export function Profile({ user }: { user: any }) {
  const { post, refreshIdentity } = useApi();
  const [error, setError] = useState<unknown>();
  const [done, setDone] = useState('');
  const [pending, setPending] = useState(false);

  async function change(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = e.currentTarget;

    setError(null);
    setDone('');
    setPending(true);

    try {
      const result = await post('/api/auth/password', Object.fromEntries(new FormData(form)));
      form.reset();
      setDone('Пароль изменён.');
      notifySessionChange();
      if (result.redirect_url && new URL(result.redirect_url, location.origin).origin === location.origin) {
        location.assign(result.redirect_url);
        return;
      }
      await refreshIdentity();
    } catch (err) {
      setError(err);
    } finally {
      setPending(false);
    }
  }

  return (
    <section className="panel narrow">
      <h2>{user.must_change_password ? 'Установите новый пароль' : 'Профиль'}</h2>
      <p>
        {user.display_name || user.name} <span className="muted">{user.email}</span>
      </p>
      {user.must_change_password && (
        <p className="notice">Перед началом работы замените первоначальный пароль.</p>
      )}
      <form onSubmit={change}>
        <label>
          Текущий пароль
          <input name="current_password" type="password" autoComplete="current-password" required />
        </label>
        <label>
          Новый пароль
          <input
            name="new_password"
            type="password"
            autoComplete="new-password"
            minLength={12}
            required
          />
        </label>
        <ErrorMessage error={error} />
        {done && (
          <p role="status" className="success">
            {done}
          </p>
        )}
        <button className="primary" disabled={pending}>
          {pending ? 'Сохранение…' : 'Изменить пароль'}
        </button>
      </form>
      {!user.must_change_password && !pending && <OwnerRecovery />}
    </section>
  );
}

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
