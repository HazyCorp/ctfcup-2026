"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { KEY, api } from "../../lib/api.js";
import { price } from "../../lib/price.js";

function newRoom() {
  const buf = new Uint8Array(6);
  crypto.getRandomValues(buf);
  return "r_" + Array.from(buf, (b) => b.toString(16).padStart(2, "0")).join("");
}

function storedRoom() {
  let r = localStorage.getItem("ws_room");
  if (!r) {
    r = newRoom();
    localStorage.setItem("ws_room", r);
  }
  return r;
}

export default function ChatPage() {
  const [room, setRoom] = useState("r_...");
  const [messages, setMessages] = useState([]);
  const [text, setText] = useState("");
  const [cost, setCost] = useState(150);
  const [term, setTerm] = useState("");
  const [found, setFound] = useState(null);
  const [advanced, setAdvanced] = useState(false);
  const [raw, setRaw] = useState("");
  const [status, setStatus] = useState("");
  const wsRef = useRef(null);

  useEffect(() => {
    if (!localStorage.getItem(KEY)) {
      location.replace("/login");
      return;
    }
    setRoom(storedRoom());
    api("/api/balance")
      .then((r) => {
        if (r.status === 200 && r.body) setCost(r.body.chat_cost);
      })
      .catch(() => {});
  }, []);

  const connect = useCallback((roomID) => {
    if (wsRef.current) {
      wsRef.current.close();
      wsRef.current = null;
    }
    const proto = location.protocol === "https:" ? "wss" : "ws";
    const url = proto + "://" + location.host + "/api/chat/ws?token=" +
      encodeURIComponent(localStorage.getItem(KEY) || "");
    const ws = new WebSocket(url);
    wsRef.current = ws;
    ws.onopen = () => {
      setStatus("Подключено · " + roomID);
      ws.send(JSON.stringify({ action: "list", room: roomID }));
    };
    ws.onmessage = (ev) => {
      let data;
      try {
        data = JSON.parse(ev.data);
      } catch (err) {
        return;
      }
      if (Array.isArray(data.messages)) {
        setMessages(data.messages);
      } else if (data.error) {
        setStatus(data.error);
      }
    };
    ws.onclose = () => setStatus("Соединение закрыто");
    ws.onerror = () => setStatus("Бэкенд недоступен. Попробуйте позже.");
  }, []);

  const refresh = useCallback(() => {
    if (wsRef.current && wsRef.current.readyState === 1) {
      wsRef.current.send(JSON.stringify({ action: "list", room: room }));
    }
  }, [room]);

  useEffect(() => {
    if (room !== "r_...") connect(room);
    return () => {
      if (wsRef.current) wsRef.current.close();
    };
  }, [room, connect]);

  function syncAdvanced(value) {
    setRaw(JSON.stringify({ text: value }, null, 2));
  }

  async function sendMsg(ev) {
    ev.preventDefault();
    if (!text.trim()) return;
    const r = await api("/api/chat/message", {
      method: "POST",
      body: JSON.stringify({ room: room, text: text })
    });
    if (r.status === 200) {
      setText("");
      setStatus("Отправлено · " + price(cost));
      refresh();
      return;
    }
    if (r.status === 402) {
      setStatus("Не хватает баланса — пополните в разделе «Оплата»");
      return;
    }
    setStatus((r.body && r.body.error) || "Сообщение не отправлено");
  }

  async function attach(ev) {
    const file = ev.target.files && ev.target.files[0];
    if (!file) return;
    const fd = new FormData();
    fd.append("file", file);
    const res = await fetch("/api/chat/attachments", {
      method: "POST",
      body: fd,
      headers: { Authorization: "Bearer " + (localStorage.getItem(KEY) || "") }
    });
    let body = null;
    try {
      body = await res.json();
    } catch (err) {}
    if (res.status === 200 && body && body.name) {
      await api("/api/chat/message", {
        method: "POST",
        body: JSON.stringify({ room: room, text: "прикрепил файл", attachment: body.name })
      });
      setStatus("Файл прикреплён");
      refresh();
    } else {
      setStatus("Не удалось прикрепить файл");
    }
    ev.target.value = "";
  }

  async function search(ev) {
    ev.preventDefault();
    let query;
    if (advanced) {
      try {
        query = JSON.parse(raw);
      } catch (err) {
        setFound([]);
        setStatus("Расширенный запрос должен быть валидным JSON");
        return;
      }
    } else {
      query = { text: term };
    }
    const r = await api("/api/chat/search", {
      method: "POST",
      body: JSON.stringify({ room: room, query: query })
    });
    if (r.status === 200 && r.body) {
      setFound(r.body.messages || []);
      setStatus("Найдено: " + (r.body.messages || []).length);
      return;
    }
    setFound([]);
    setStatus((r.body && r.body.error) || "Поиск не удался");
  }

  function joinRoom(ev) {
    ev.preventDefault();
    const next = room.trim();
    localStorage.setItem("ws_room", next);
    setRoom(next);
    if (next !== room) return;
    connect(next);
  }

  return (
    <section className="authpage">
      <div className="wrap">
        <div className="card feed-card">
          <h1>Чат поддержки</h1>
          <p className="sub">
            Твоя личная комната наблюдателя. Сообщение стоит {price(cost)},
            списывается после отправки. Дежурный по станции читает её в админке,
            ответ придёт сюда.
          </p>
          <form className="roomform" onSubmit={joinRoom}>
            <input value={room} maxLength={64}
              onChange={(e) => setRoom(e.target.value)} />
            <button className="btn" type="submit">Зайти</button>
          </form>

          <form className="ticketsearch" onSubmit={search}>
            <input
              type="text"
              placeholder={advanced ? "не используется" : "Искать в переписке"}
              value={term}
              disabled={advanced}
              onChange={(e) => {
                setTerm(e.target.value);
                if (advanced) syncAdvanced(e.target.value);
              }}
            />
            <button className="btn" type="submit">Искать</button>
          </form>
          <p className="sub" style={{ marginTop: 8 }}>
            <button className="btn small" type="button"
              onClick={() => {
                const next = !advanced;
                setAdvanced(next);
                if (next) syncAdvanced(term);
                setFound(null);
              }}>
              {advanced ? "Обычный поиск" : "Расширенный запрос"}
            </button>
            {" "}
            расширенный принимает JSON-фильтр: <code className="ws-ref">{"{ \"text\": \"...\" }"}</code>
          </p>
          {advanced && (
            <textarea
              className="ticketarea"
              rows={5}
              spellCheck="false"
              value={raw}
              onChange={(e) => setRaw(e.target.value)}
            />
          )}
          {found !== null && (
            <div className="chatlog">
              {found.map((m) => (
                <div key={m.id} className="chat-row">
                  <span className="when">{new Date(m.created * 1000).toLocaleString("ru-RU")}</span>
                  <span className="who">{m.user}</span>
                  {m.room}
                  {" · "}
                  {m.text}
                </div>
              ))}
              {found.length === 0 && <p className="sub">Ничего не найдено.</p>}
            </div>
          )}

          <div className="chatlog">
            {messages.map((m) => (
              <div key={m.id} className="chat-row">
                <span className="when">{new Date(m.created * 1000).toLocaleTimeString("ru-RU")}</span>
                <span className="who">{m.user}</span>
                {m.text}
                {m.attachment && (
                  <> <a href={"/api/chat/attachments?name=" + encodeURIComponent(m.attachment)}>&#128206; файл</a></>
                )}
              </div>
            ))}
            {messages.length === 0 && <p className="sub">Сообщений пока нет.</p>}
          </div>
          <form className="chatform" onSubmit={sendMsg}>
            <input type="text" maxLength={4096} placeholder="Сообщение"
              value={text} onChange={(e) => setText(e.target.value)} />
            <label className="btn" style={{ cursor: "pointer" }}>
              &#128206;
              <input type="file" hidden onChange={attach} />
            </label>
            <button className="btn primary" type="submit">Отправить</button>
          </form>
          {status && <p id="chatmsg" className="sub">{status}</p>}
        </div>
      </div>
    </section>
  );
}
