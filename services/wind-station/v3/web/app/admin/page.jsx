"use client";

import { useCallback, useEffect, useState } from "react";
import { KEY, api } from "../../lib/api.js";
import { price } from "../../lib/price.js";

const tabs = [
  { id: "logins", label: "Входы" },
  { id: "observations", label: "Наблюдения" },
  { id: "tickets", label: "Заявки" },
  { id: "chats", label: "Чаты" }
];

function when(v) {
  return new Date(v * 1000).toLocaleString("ru-RU");
}

export default function AdminPage() {
  const [ready, setReady] = useState(false);
  const [denied, setDenied] = useState(false);
  const [tab, setTab] = useState("logins");
  const [logins, setLogins] = useState([]);
  const [observations, setObservations] = useState([]);
  const [tickets, setTickets] = useState([]);
  const [rooms, setRooms] = useState([]);
  const [room, setRoom] = useState("");
  const [messages, setMessages] = useState([]);
  const [reply, setReply] = useState({ id: 0, text: "" });
  const [notice, setNotice] = useState("");

  useEffect(() => {
    if (!localStorage.getItem(KEY)) {
      location.replace("/login");
      return;
    }
    api("/api/context")
      .then((r) => {
        if (r.status === 401) {
          location.replace("/login");
          return;
        }
        if (!r.body || !r.body.is_admin) {
          setDenied(true);
          setReady(true);
          return;
        }
        setReady(true);
      })
      .catch(() => setDenied(true));
  }, []);

  const load = useCallback(() => {
    api("/api/admin/logins?limit=200").then((r) => {
      if (r.status === 200 && Array.isArray(r.body)) setLogins(r.body);
    });
    api("/api/admin/observations").then((r) => {
      if (r.status === 200) setObservations(Array.isArray(r.body) ? r.body : (r.body && r.body.observations) || []);
    });
    api("/api/admin/tickets").then((r) => {
      if (r.status === 200 && Array.isArray(r.body)) setTickets(r.body);
    });
    api("/api/admin/chat/rooms").then((r) => {
      if (r.status === 200 && r.body && Array.isArray(r.body.rooms)) setRooms(r.body.rooms);
    });
  }, []);

  useEffect(() => {
    if (ready && !denied) load();
  }, [ready, denied, load]);

  const openRoom = useCallback((id) => {
    setRoom(id);
    api("/api/admin/chat/rooms/" + encodeURIComponent(id)).then((r) => {
      if (r.status === 200 && r.body && Array.isArray(r.body.messages)) setMessages(r.body.messages);
      else setMessages([]);
    });
  }, []);

  async function sendReply(ev) {
    ev.preventDefault();
    if (!reply.text.trim()) return;
    const r = await api("/api/tickets/" + reply.id + "/reply", {
      method: "POST",
      body: JSON.stringify({ text: reply.text })
    });
    setNotice(r.status === 200 ? "Ответ отправлен." : "Ответ не отправлен.");
    setReply({ id: 0, text: "" });
    load();
  }

  if (denied) {
    return (
      <section className="adminwrap">
        <div className="wrap">
          <div className="card auth-card">
            <h1>Админка</h1>
            <p className="err">Доступ запрещён: нужны права дежурного по станции.</p>
          </div>
        </div>
      </section>
    );
  }

  if (!ready) return null;

  const loginsByUser = {};
  for (const l of logins) {
    loginsByUser[l.username] = (loginsByUser[l.username] || 0) + 1;
  }

  return (
    <section className="adminwrap">
      <div className="wrap">
        <div className="pagehead" style={{ padding: "0 0 18px", border: "none", background: "none" }}>
          <h1>Админка станции</h1>
          <p className="sub">
            Журнал входов, наблюдения, заявки и переписка чатов — всё в одном окне.
          </p>
        </div>

        {notice && <p className="ok">{notice}</p>}

        <div className="tabs" role="tablist">
          {tabs.map((t) => (
            <button
              key={t.id}
              role="tab"
              aria-selected={tab === t.id}
              onClick={() => setTab(t.id)}
            >
              {t.label}
            </button>
          ))}
        </div>

        {tab === "logins" && (
          <div className="panel">
            <div className="card">
              <h3>Входы наблюдателей</h3>
              <p className="sub">
                {logins.length} записей, {Object.keys(loginsByUser).length} наблюдателей.
                Неудачные попытки пишутся так же, как удачные.
              </p>
              <div className="tablewrap">
                <table className="grid-table">
                  <thead>
                    <tr>
                      <th>Когда</th><th>Наблюдатель</th><th>Итог</th><th>IP</th><th>Клиент</th>
                    </tr>
                  </thead>
                  <tbody>
                    {logins.map((l) => (
                      <tr key={l.id}>
                        <td className="mono">{when(l.created)}</td>
                        <td>{l.username}</td>
                        <td>
                          <span className={"badge " + (l.success ? "yes" : "no")}>
                            {l.success ? "вошёл" : "отказ"}
                          </span>
                        </td>
                        <td className="mono">{l.ip}</td>
                        <td>{l.user_agent}</td>
                      </tr>
                    ))}
                    {logins.length === 0 && (
                      <tr><td colSpan="5" className="sub">Записей пока нет.</td></tr>
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          </div>
        )}

        {tab === "observations" && (
          <div className="card">
            <h3>Наблюдения</h3>
            <div className="tablewrap">
              <table className="grid-table">
                <thead>
                  <tr>
                    <th>Когда</th><th>Автор</th><th>Город</th><th>°C</th><th>м/с</th><th>гПа</th>
                  </tr>
                </thead>
                <tbody>
                  {observations.map((o) => (
                    <tr key={o.id}>
                      <td className="mono">{when(o.created)}</td>
                      <td>{o.username}</td>
                      <td>{o.city}</td>
                      <td>{Math.round(o.temperature * 10) / 10}</td>
                      <td>{Math.round(o.wind_speed * 10) / 10}</td>
                      <td>{Math.round(o.pressure * 10) / 10}</td>
                    </tr>
                  ))}
                  {observations.length === 0 && (
                    <tr><td colSpan="6" className="sub">Наблюдений нет.</td></tr>
                  )}
                </tbody>
              </table>
            </div>
          </div>
        )}

        {tab === "tickets" && (
          <div className="card">
            <h3>Заявки</h3>
            {tickets.length === 0 && <p className="sub">Заявок нет.</p>}
            {tickets.map((t) => (
              <div key={t.id} className="tresults">
                <p>
                  <b>{t.username}</b> · {when(t.created)}
                  <br />
                  {t.text}
                </p>
                {(t.replies || []).map((rp) => (
                  <p className="treply" key={rp.id}>ответ: {rp.text}</p>
                ))}
                {reply.id === t.id ? (
                  <form className="ticketsearch" onSubmit={sendReply}>
                    <input
                      autoFocus
                      value={reply.text}
                      onChange={(e) => setReply({ id: t.id, text: e.target.value })}
                    />
                    <button className="btn" type="submit">Отправить</button>
                    <button className="btn" type="button" onClick={() => setReply({ id: 0, text: "" })}>
                      Отмена
                    </button>
                  </form>
                ) : (
                  <p>
                    <button className="btn small" type="button" onClick={() => setReply({ id: t.id, text: "" })}>
                      Ответить
                    </button>
                  </p>
                )}
              </div>
            ))}
          </div>
        )}

        {tab === "chats" && (
          <div className="split">
            <ul className="roomlist">
              {rooms.map((r) => (
                <li key={r.id}>
                  <button
                    type="button"
                    aria-current={room === r.id}
                    onClick={() => openRoom(r.id)}
                  >
                    {r.id}
                    <br />
                    <span className="sub">{r.user}</span>
                  </button>
                </li>
              ))}
              {rooms.length === 0 && <li className="sub">Комнат нет.</li>}
            </ul>
            <div className="chatlog">
              {messages.map((m) => (
                <div key={m.id} className="chat-row">
                  <span className="when">{when(m.created)}</span>
                  <span className="who">{m.user}</span>
                  {m.text}
                </div>
              ))}
              {messages.length === 0 && (
                <p className="sub">Выберите комнату слева.</p>
              )}
            </div>
          </div>
        )}

        <p className="sub" style={{ marginTop: 18 }}>
          Стоимость сообщения в чате сверяется с балансом наблюдателя;
          операции видны в <a href="/billing">оплате</a> у самого наблюдателя.
          {" "}Текущая цена — {price(150)}.
        </p>
      </div>
    </section>
  );
}
