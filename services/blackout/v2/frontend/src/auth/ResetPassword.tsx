import { notifySessionChange } from '../session';
import { useState } from 'react';
import { useApi } from '../api';
import { ErrorMessage } from '../ui';
import { Brand } from '../app/Brand';

export function ResetPassword({ back }: { back: () => void }) {
  const { post } = useApi();
  const [error, setError] = useState<unknown>(),
    [pending, setPending] = useState(false),
    [done, setDone] = useState(false);

  return (
    <main className="startup">
      <Brand />
      <section className="panel">
        <h2>Восстановление доступа</h2>
        {done ? (
          <p role="status" className="success">
            Пароль установлен. Войдите с новым паролем.
          </p>
        ) : (
          <form
            onSubmit={async (e) => {
              e.preventDefault();

              const values = Object.fromEntries(new FormData(e.currentTarget));

              setPending(true);
              setError(null);

              try {
                await post('/api/auth/reset', values);
                notifySessionChange();
                setDone(true);
              } catch (e) {
                setError(e);
              } finally {
                setPending(false);
              }
            }}
          >
            <p className="muted">Введите одноразовый код от администратора. Он действует 15 минут для учётной записи, которая состоит в одной организации.</p>
            <label>
              Одноразовый код
              <input name="code" required autoComplete="one-time-code" />
            </label>
            <label>
              Новый пароль
              <input
                type="password"
                name="new_password"
                required
                minLength={12}
                autoComplete="new-password"
              />
            </label>

            <ErrorMessage error={error} />
            <button className="primary" disabled={pending}>
              Установить пароль
            </button>
          </form>
        )}

        <button className="text-button" onClick={back}>
          Вернуться ко входу
        </button>
      </section>
    </main>
  );
}
