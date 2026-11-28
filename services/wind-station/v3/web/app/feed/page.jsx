"use client";

import { useCallback, useEffect, useState } from "react";
import { api } from "../../lib/api.js";

export default function FeedPage() {
  const [rows, setRows] = useState([]);
  const [error, setError] = useState("");

  const load = useCallback(() => {
    api("/api/feed").then((r) => {
      if (r.status === 200 && Array.isArray(r.body)) {
        setRows(r.body);
        setError("");
      } else {
        setError("Бэкенд недоступен. Попробуйте позже.");
      }
    }).catch(() => setError("Бэкенд недоступен. Попробуйте позже."));
  }, []);

  useEffect(() => {
    load();
    const t = setInterval(load, 30000);
    return () => clearInterval(t);
  }, [load]);

  return (
    <section className="authpage">
      <div className="wrap">
        <div className="card feed-card">
          <h1>Общая лента наблюдений</h1>
          <p className="sub">
            Свежие показания станций сообщества — последние 50. Свои заносит{" "}
            <a href="/cabinet">личный кабинет</a>.
          </p>
          <table className="obs">
            <thead>
              <tr>
                <th>Наблюдатель</th><th>Город</th><th>Когда</th><th>&#176;C</th>
                <th>м/с</th><th>гПа</th><th>%</th><th>мм</th>
              </tr>
            </thead>
            <tbody>
              {rows.map((o) => (
                <tr key={o.id}>
                  <td>{o.username}</td><td>{o.city}</td>
                  <td>{new Date(o.created * 1000).toLocaleString("ru-RU")}</td>
                  <td>{o.temperature}</td><td>{o.wind_speed}</td><td>{o.pressure}</td>
                  <td>{o.humidity}</td><td>{o.precipitation}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {rows.length === 0 && <p className="sub">Пока никто не занёс показаний.</p>}
          {error && <div className="err">{error}</div>}
          <button className="btn" type="button" onClick={load}>Обновить</button>
        </div>
      </div>
    </section>
  );
}
