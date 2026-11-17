import { useState, type FormEvent } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { post } from '../api';
import { ErrorMessage } from '../ui';
import { ResetPassword } from './ResetPassword';
import { Brand } from '../app/Brand';

export function Login() {
  const query = useQueryClient();

  const [register, setRegister] = useState(false);
  const [resetting, setResetting] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>();

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    setPending(true);
    setError(null);

    const values = Object.fromEntries(new FormData(e.currentTarget));

    try {
      const result = await post(`/api/auth/${register ? 'register' : 'login'}`, values);

      if (
        result.redirect_url &&
        new URL(result.redirect_url, location.origin).origin === location.origin
      ) {
        location.assign(result.redirect_url);

        return;
      }

      await query.invalidateQueries({ queryKey: ['me'] });
    } catch (err) {
      setError(err);
    } finally {
      setPending(false);
    }
  }

  if (resetting) return <ResetPassword back={() => setResetting(false)} />;

  return (
    <main className="auth-layout">
      <section className="auth-intro">
        <Brand />
        <div>
          <h1>
            Вся сеть.
            <br />
            Одна диспетчерская.
          </h1>

          <p>Состояние оборудования, оперативные переключения и работа бригад в едином журнале.</p>
          <div className="circuit" aria-hidden="true">
            <i />
            <b />
            <i />
            <b />
            <i />
          </div>
        </div>

        <p className="intro-foot">Оперативное управление распределительной сетью</p>
      </section>

      <section className="auth-form">
        <div className="auth-box">
          <h2>{register ? 'Новая организация' : 'Вход в диспетчерскую'}</h2>
          <p className="muted">
            {register
              ? 'Создайте учётную запись владельца и рабочее пространство организации.'
              : 'Используйте учётную запись вашей организации.'}
          </p>

          <form onSubmit={submit}>
            {register && (
              <>
                <label>
                  Ваше имя
                  <input name="name" autoComplete="name" required maxLength={120} />
                </label>
                <label>
                  Название организации
                  <input
                    name="organization_name"
                    autoComplete="organization"
                    required
                    maxLength={160}
                  />
                </label>
              </>
            )}

            <label>
              Электронная почта
              <input name="email" type="email" autoComplete="username" required />
            </label>
            <label>
              Пароль
              <input
                name="password"
                type="password"
                minLength={register ? 12 : undefined}
                autoComplete={register ? 'new-password' : 'current-password'}
                required
              />
            </label>

            {register && (
              <small className="muted">
                Не менее 12 символов. Подтверждение почты не требуется.
              </small>
            )}

            <ErrorMessage error={error} />
            <button className="primary" disabled={pending}>
              {pending ? 'Подождите…' : register ? 'Создать организацию' : 'Войти'}
            </button>
          </form>

          <button
            className="text-button"
            onClick={() => {
              setRegister(!register);
              setError(null);
            }}
          >
            {register ? 'У меня уже есть учётная запись' : 'Зарегистрировать организацию'}
          </button>

          <br />
          <button className="text-button" onClick={() => setResetting(true)}>
            Восстановить доступ по коду
          </button>
        </div>
      </section>
    </main>
  );
}
