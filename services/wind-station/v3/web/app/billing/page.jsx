"use client";

import { useCallback, useEffect, useState } from "react";
import { KEY, api } from "../../lib/api.js";
import { price, toKopecks } from "../../lib/price.js";

const methods = [
  { id: "card", label: "Карта" },
  { id: "sbp", label: "СБП" },
  { id: "invoice", label: "Счёт для юрлиц" }
];

export default function Billing() {
  const [balance, setBalance] = useState(null);
  const [cost, setCost] = useState(150);
  const [rows, setRows] = useState([]);
  const [amount, setAmount] = useState("500");
  const [method, setMethod] = useState("card");
  const [msg, setMsg] = useState({ kind: "", text: "" });

  const load = useCallback(() => {
    api("/api/balance/history")
      .then((r) => {
        if (r.status === 401) {
          location.replace("/login");
          return;
        }
        if (r.status === 200 && r.body) {
          setBalance(r.body.balance);
          setRows(r.body.transactions || []);
        }
      })
      .catch(() => setMsg({ kind: "err", text: "Баланс недоступен" }));
    api("/api/balance")
      .then((r) => {
        if (r.status === 200 && r.body) setCost(r.body.chat_cost);
      })
      .catch(() => {});
  }, []);

  useEffect(() => {
    if (!localStorage.getItem(KEY)) {
      location.replace("/login");
      return;
    }
    load();
  }, [load]);

  async function topup(ev) {
    ev.preventDefault();
    const kop = toKopecks(amount);
    if (kop < 100) {
      setMsg({ kind: "err", text: "Минимальная сумма — 1 ₽" });
      return;
    }
    const r = await api("/api/balance/topup", {
      method: "POST",
      body: JSON.stringify({ amount: kop, method: method })
    });
    if (r.status === 200 && r.body) {
      setBalance(r.body.balance);
      setMsg({ kind: "ok", text: "Баланс пополнен на " + price(kop) });
      load();
    } else {
      setMsg({ kind: "err", text: (r.body && r.body.error) || "Платёж не прошёл" });
    }
  }

  return (
    <section className="authpage">
      <div className="wrap">
        <div className="card auth-card">
          <h1>Оплата услуг</h1>
          <p className="sub">
            Сообщение в чат поддержки стоит {price(cost)}. Списывается после
            отправки, при нехватке — сообщение не уходит.
          </p>

          <div className="balance">
            <b>{balance === null ? "—" : price(balance)}</b>
            <span>доступно на балансе</span>
          </div>

          <form onSubmit={topup}>
            <label>
              Сумма, ₽
              <input
                className="field"
                type="number"
                min="1"
                step="1"
                value={amount}
                onChange={(e) => setAmount(e.target.value)}
              />
            </label>
            <div className="paymethods">
              {methods.map((m) => (
                <button
                  key={m.id}
                  type="button"
                  aria-pressed={method === m.id}
                  onClick={() => setMethod(m.id)}
                >
                  {m.label}
                </button>
              ))}
            </div>
            <button className="btn primary" type="submit">Пополнить</button>
          </form>

          {msg.text && <p id="paymsg" className={msg.kind}>{msg.text}</p>}

          <h3>История операций</h3>
          {rows.length === 0 ? (
            <p className="sub">Операций пока нет.</p>
          ) : (
            <ul className="ledger">
              {rows.map((t) => (
                <li key={t.id}>
                  <span className="kind">
                    {t.kind === "chat" ? "чат · " + t.note : "пополнение · " + t.note}
                    {" · "}
                    {new Date(t.created * 1000).toLocaleString("ru-RU")}
                  </span>
                  <span className={t.amount >= 0 ? "pos" : "neg"}>{price(t.amount)}</span>
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    </section>
  );
}
