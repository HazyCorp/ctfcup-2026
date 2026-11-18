import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { ErrorMessage } from '../ui';

export function OwnerRecovery() {
  const { post } = useApi();
  const [code, setCode] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>();

  async function issue(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget;
    const password = new FormData(form).get('current_password');
    setPending(true);
    setError(null);
    try {
      const result = await post<{ code: string }>('/api/auth/recovery-code', {
        current_password: password,
      });
      form.reset();
      setCode(result.code);
    } catch (err) {
      setError(err);
    } finally {
      setPending(false);
    }
  }

  return (
    <section>
      <h3>Запасной код восстановления</h3>
      <p>Сохраните код в менеджере паролей. Он позволит один раз восстановить доступ, в том числе при работе в нескольких организациях. Новый код или смена пароля аннулирует прежний код.</p>
      {code ? (
        <>
          <p role="status" className="notice">
            <code style={{ overflowWrap: 'anywhere' }}>{code}</code>
          </p>
          <button type="button" onClick={() => setCode('')}>Скрыть код</button>
        </>
      ) : (
        <form onSubmit={issue}>
          <label>
            Пароль для выдачи кода
            <input type="password" name="current_password" autoComplete="current-password" required />
          </label>
          <ErrorMessage error={error} />
          <button type="submit" disabled={pending}>Получить новый запасной код</button>
        </form>
      )}
    </section>
  );
}
