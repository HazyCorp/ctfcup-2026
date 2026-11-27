"use client";

import { useEffect, useRef, useState } from "react";
import { KEY, api } from "../../lib/api.js";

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
  const [status, setStatus] = useState("");
  const wsRef = useRef(null);

  useEffect(() => {
    if (!localStorage.getItem(KEY)) {
      location.replace("/login");
      return;
    }
    setRoom(storedRoom());
  }, []);

  const connect = (roomID) => {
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
      } else if (data.ok) {
        ws.send(JSON.stringify({ action: "list", room: roomID }));
      }
    };
    ws.onclose = () => setStatus("Соединение закрыто");
    ws.onerror = () => setStatus("Бэкенд недоступен. Попробуйте позже.");
  };

  useEffect(() => {
    if (room !== "r_...") connect(room);
    return () => {
      if (wsRef.current) wsRef.current.close();
    };
    // eslint-disable-next-line
  }, [room]);

  async function attach(ev) {
    const file = ev.target.files && ev.target.files[0];
    if (!file) return;
    const fd = new FormData();
    fd.append("file", file);
    const res = await fetch("/api/uploads", {
      method: "POST",
      body: fd,
      headers: { Authorization: "Bearer " + (localStorage.getItem(KEY) || "") }
    });
    let body = null;
    try {
      body = await res.json();
    } catch (err) {}
    if (res.status === 200 && body && body.id && wsRef.current) {
      wsRef.current.send(JSON.stringify({
        action: "send", room: room, text: "прикрепил файл", attachment: body.id
      }));
      setStatus("Файл прикреплён");
    } else {
      setStatus("Не удалось прикрепить файл");
    }
    ev.target.value = "";
  }

  function sendMsg(ev) {
    ev.preventDefault();
    if (!text.trim() || !wsRef.current) return;
    wsRef.current.send(JSON.stringify({ action: "send", room: room, text: text }));
    setText("");
  }

  function joinRoom(ev) {
    ev.preventDefault();
    localStorage.setItem("ws_room", room.trim());
    connect(room.trim());
  }

  return (
    <section className="authpage">
      <div className="wrap">
        <div className="card feed-card">
          <h1>Чат поддержки</h1>
          <p className="sub">
            Твоя личная комната наблюдателя. Администраторы станции читают
            её в админке, ответ придёт сюда.
          </p>
          <form className="roomform" onSubmit={joinRoom}>
            <input value={room} maxLength={64}
              onChange={(e) => setRoom(e.target.value)} />
            <button className="btn" type="submit">Зайти</button>
          </form>
          <div className="chatlog">
            {messages.map((m) => (
              <div key={m.id} className="chat-row">
                <span className="when">{new Date(m.created * 1000).toLocaleTimeString("ru-RU")}</span>
                <span className="who">{m.user}</span>
                {m.text}
                {m.attachment && (
                  <> <a href={"/api/uploads/" + m.attachment}>&#128206; файл</a></>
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
          {status && <p className="sub">{status}</p>}
        </div>
      </div>
    </section>
  );
}
