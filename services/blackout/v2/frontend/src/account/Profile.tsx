import { OwnerRecovery } from './OwnerRecovery';
import { notifySessionChange } from '../session';
import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { ErrorMessage } from '../ui';
import { resumeAuthorization } from '../auth/resumeAuthorization';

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
      if (!resumeAuthorization(result.redirect_url)) await refreshIdentity();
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
