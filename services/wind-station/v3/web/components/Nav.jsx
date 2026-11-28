"use client";

import { useEffect, useState } from "react";
import { KEY, api } from "../lib/api.js";

export default function Nav() {
  const [state, setState] = useState({ authed: false, admin: false });

  useEffect(() => {
    if (!localStorage.getItem(KEY)) return;
    api("/api/context")
      .then((r) => {
        if (r.status === 200 && r.body) {
          setState({ authed: true, admin: !!r.body.is_admin });
        } else if (r.status === 401) {
          localStorage.removeItem(KEY);
        }
      })
      .catch(() => setState({ authed: true, admin: false }));
  }, []);

  function logout(ev) {
    ev.preventDefault();
    localStorage.removeItem(KEY);
    location.assign("/login");
  }

  return (
    <header className="top">
      <div className="wrap">
        <nav>
          <a className="brand" href="/">&#127788; Wind Station</a>
          <a href="/feed">Лента</a>
          <a href="/cities">Города</a>
          <a href="/map">Карта</a>
          <a href="/tariffs">Тарифы</a>
          <span className="auth">
            {state.authed && <a href="/chat">Чат</a>}
            {state.authed && <a href="/cabinet">Кабинет</a>}
            {state.authed && <a href="/billing">Оплата</a>}
            {state.admin && <a href="/admin">Админка</a>}
            {!state.authed && <a href="/login">Войти</a>}
            {!state.authed && (
              <a className="cta" href="/register">Регистрация</a>
            )}
            {state.authed && (
              <a href="/login" onClick={logout}>Выйти</a>
            )}
          </span>
        </nav>
      </div>
    </header>
  );
}
