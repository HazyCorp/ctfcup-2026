"use client";

import { useEffect, useState } from "react";
import { api } from "../../lib/api.js";
import { price } from "../../lib/price.js";

export default function Tariffs() {
  const [cost, setCost] = useState(150);

  useEffect(() => {
    api("/api/balance")
      .then((r) => {
        if (r.status === 200 && r.body && typeof r.body.chat_cost === "number") {
          setCost(r.body.chat_cost);
        }
      })
      .catch(() => {});
  }, []);

  return (
    <>
      <section className="pagehead">
        <div className="wrap">
          <h1>Тарифы</h1>
          <p className="sub">
            Публиковать наблюдения бесплатно всегда. Платные только услуги,
            которые кто-то проверяет руками.
          </p>
        </div>
      </section>
      <section className="how">
        <div className="wrap planlist">
          <article className="card">
            <div className="plan">
              <div>
                <h3>Наблюдатель</h3>
                <p>Станция, лента, до 100 наблюдений в сутки.</p>
              </div>
              <span className="price">0 ₽</span>
            </div>
          </article>
          <article className="card">
            <div className="plan">
              <div>
                <h3>Сообщение в чат поддержки</h3>
                <p>
                  Каждый абзац читает дежурный по станции, поэтому он не
                  бесплатный. История переписки и вложения включены.
                </p>
              </div>
              <span className="price">{price(cost)}</span>
            </div>
          </article>
          <article className="card">
            <div className="plan">
              <div>
                <h3>Заявка в проверку данных</h3>
                <p>
                  Разбор спорного наблюдения с ответом в кабинете. Пока заявок
                  мало — бесплатно.
                </p>
              </div>
              <span className="price">0 ₽</span>
            </div>
          </article>
          <article className="card">
            <div className="plan">
              <div>
                <h3>Архив глубже 40 минут</h3>
                <p>
                  Старые показания и сообщения станции автоматически вычищаются,
                  чтобы не раздувать хранилище. Долгое хранение — по договору.
                </p>
              </div>
              <span className="price">по договору</span>
            </div>
          </article>
        </div>
        <div className="wrap" style={{ marginTop: 24 }}>
          <p className="actions">
            <a className="btn primary" href="/billing">Пополнить баланс</a>
            <a className="btn" href="/cabinet">История операций</a>
          </p>
        </div>
      </section>
    </>
  );
}
