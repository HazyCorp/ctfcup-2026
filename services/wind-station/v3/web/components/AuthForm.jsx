"use client";

import { useEffect, useState } from "react";
import { KEY, api } from "../lib/api.js";

export default function AuthForm({ mode, title, sub, submitLabel, switchText }) {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [msg, setMsg] = useState("");
  const [ok, setOk] = useState(false);

  useEffect(() => {
    if (!localStorage.getItem(KEY)) return;
    api("/api/context").then((r) => {
      if (r.status === 200) {
        location.replace("/cabinet");
      } else if (r.status === 401) {
        localStorage.removeItem(KEY);
      }
    });
  }, []);

  function errText(status) {
    if (mode === "register" && status === 409) return "Такое имя уже занято.";
    if (status === 401) return "Неверный логин или пароль.";
    if (status === 400 || status === 422) return "Логин — от 3 символов, пароль — от 6.";
    return "Бэкенд недоступен. Попробуйте позже.";
  }

  async function submit(ev) {
    ev.preventDefault();
    setMsg("");
    const r = await api("/api/" + mode, {
      method: "POST",
      body: JSON.stringify({ username: username, password: password })
    }).catch(() => ({ status: 0 }));
    if (r.status === 200 && r.body && r.body.token) {
      localStorage.setItem(KEY, r.body.token);
      location.replace("/cabinet");
      return;
    }
    setOk(false);
    setMsg(errText(r.status));
  }

  return (
    <section className="authpage">
      <div className="wrap">
        <div className="card auth-card">
          <h1>{title}</h1>
          <p className="sub">{sub}</p>
          <form onSubmit={submit}>
            <label>
              Логин
              <input value={username} onChange={(e) => setUsername(e.target.value)}
                minLength={3} maxLength={64} required autoFocus />
            </label>
            <label>
              Пароль
              <input type="password" value={password}
                onChange={(e) => setPassword(e.target.value)}
                minLength={6} maxLength={128} required />
            </label>
            <button className="btn primary" type="submit">{submitLabel}</button>
          </form>
          <p className="switch">{switchText}</p>
          {msg && <div className={ok ? "ok" : "err"}>{msg}</div>}
        </div>
      </div>
    </section>
  );
}
