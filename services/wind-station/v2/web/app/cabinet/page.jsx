"use client";

import { useCallback, useEffect, useState } from "react";
import { KEY, api } from "../../lib/api.js";

function toLogin() {
  localStorage.removeItem(KEY);
  location.replace("/login");
}

export default function CabinetPage() {
  const [me, setMe] = useState(null);
  const [context, setContext] = useState("");
  const [obs, setObs] = useState([]);
  const [tickets, setTickets] = useState([]);
  const [notice, setNotice] = useState("");

  const [form, setForm] = useState({
    city: "", temperature: "", wind_speed: "", pressure: "", humidity: "", precipitation: ""
  });
  const [ticketText, setTicketText] = useState("");
  const [previewHTML, setPreviewHTML] = useState("");
  const [query, setQuery] = useState("");
  const [tpl, setTpl] = useState("");
  const [tplOut, setTplOut] = useState("");
  const [tpls, setTpls] = useState([]);

  const loadObs = useCallback(() => {
    api("/api/observations").then((r) => {
      if (r.status === 200 && Array.isArray(r.body)) setObs(r.body);
    });
  }, []);

  const loadTickets = useCallback(() => {
    api("/api/tickets").then((r) => {
      if (r.status === 200 && Array.isArray(r.body)) setTickets(r.body);
    });
  }, []);

  const loadTpls = useCallback(() => {
    api("/api/templates").then((r) => {
      if (r.status === 200 && Array.isArray(r.body)) setTpls(r.body);
    });
  }, []);

  useEffect(() => {
    if (!localStorage.getItem(KEY)) {
      toLogin();
      return;
    }
    api("/api/context").then((r) => {
      if (r.status === 401) {
        toLogin();
        return;
      }
      if (r.status === 200 && r.body) {
        setMe(r.body.username);
        setContext(r.body.context);
        loadObs();
        loadTickets();
        loadTpls();
      }
    });
  }, [loadObs, loadTickets, loadTpls]);

  async function saveContext(ev) {
    ev.preventDefault();
    const r = await api("/api/context", { method: "POST", body: JSON.stringify({ context: context }) });
    setNotice(r.status === 200 ? "Контекст сохранён." : "Не удалось сохранить контекст.");
  }

  async function submitObservation(ev) {
    ev.preventDefault();
    const r = await api("/api/observations", {
      method: "POST",
      body: JSON.stringify({
        city: form.city,
        temperature: parseFloat(form.temperature),
        wind_speed: parseFloat(form.wind_speed),
        pressure: parseFloat(form.pressure),
        humidity: parseFloat(form.humidity),
        precipitation: parseFloat(form.precipitation)
      })
    });
    if (r.status === 200) {
      setForm({ city: "", temperature: "", wind_speed: "", pressure: "", humidity: "", precipitation: "" });
      setNotice("Показания записаны.");
      loadObs();
    } else if (r.status === 401) {
      toLogin();
    } else {
      setNotice("Проверь значения: нужны числа в допустимых пределах.");
    }
  }

  async function submitTicket(ev) {
    ev.preventDefault();
    const r = await api("/api/tickets", { method: "POST", body: JSON.stringify({ text: ticketText }) });
    if (r.status === 200) {
      setTicketText("");
      setNotice("Заявка отправлена.");
      loadTickets();
    } else if (r.status === 401) {
      toLogin();
    } else {
      setNotice("Опишите проблему подробнее (от 3 символов).");
    }
  }

  async function doPreview(ev) {
    ev.preventDefault();
    const r = await api("/api/tickets/preview", {
      method: "POST",
      body: JSON.stringify({ markdown: ticketText })
    });
    if (r.status === 200 && r.body) setPreviewHTML(r.body.html);
  }

  async function doSearch(ev) {
    ev.preventDefault();
    const q = query.trim();
    if (!q) {
      loadTickets();
      return;
    }
    const r = await api("/api/tickets?q=" + encodeURIComponent(q));
    if (r.status === 200 && Array.isArray(r.body)) setTickets(r.body);
  }

  async function doTemplate(ev) {
    ev.preventDefault();
    const r = await api("/api/templates/preview", {
      method: "POST",
      body: JSON.stringify({ template: tpl })
    });
    if (r.status === 200 && r.body) setTplOut(r.body.text);
    else if (r.status === 400) setTplOut("Ошибка в шаблоне.");
  }

  async function saveTemplate(ev) {
    ev.preventDefault();
    const r = await api("/api/templates", {
      method: "POST",
      body: JSON.stringify({ template: tpl })
    });
    if (r.status === 200) {
      setNotice("Шаблон сохранён.");
      loadTpls();
    } else if (r.status === 401) {
      toLogin();
    } else {
      setNotice("Не удалось сохранить шаблон.");
    }
  }

  return (
    <section className="authpage">
      <div className="wrap">
        <div id="cabinet">
          {notice && <div className="ok">{notice}</div>}
          <div className="card auth-card">
            <h2>Личный кабинет</h2>
            <p className="sub">Наблюдатель: <b>{me}</b></p>
            <h3>Новые наблюдения</h3>
            <form className="obsform" onSubmit={submitObservation}>
              <label className="wide">
                Город
                <input value={form.city} placeholder="например, Сочи" minLength={2} maxLength={64} required
                  onChange={(e) => setForm({ ...form, city: e.target.value })} />
              </label>
              <label>
                Температура, &#176;C
                <input type="number" step="0.1" min="-90" max="60" required
                  value={form.temperature} onChange={(e) => setForm({ ...form, temperature: e.target.value })} />
              </label>
              <label>
                Ветер, м/с
                <input type="number" step="0.1" min="0" max="200" required
                  value={form.wind_speed} onChange={(e) => setForm({ ...form, wind_speed: e.target.value })} />
              </label>
              <label>
                Давление, гПа
                <input type="number" step="1" min="600" max="1100" required
                  value={form.pressure} onChange={(e) => setForm({ ...form, pressure: e.target.value })} />
              </label>
              <label>
                Влажность, %
                <input type="number" step="1" min="0" max="100" required
                  value={form.humidity} onChange={(e) => setForm({ ...form, humidity: e.target.value })} />
              </label>
              <label>
                Осадки, мм
                <input type="number" step="0.1" min="0" max="2000" required
                  value={form.precipitation} onChange={(e) => setForm({ ...form, precipitation: e.target.value })} />
              </label>
              <button className="btn primary" type="submit">Записать</button>
            </form>
            <h3>Последние наблюдения</h3>
            <table className="obs">
              <thead>
                <tr><th>Город</th><th>Когда</th><th>&#176;C</th><th>м/с</th><th>гПа</th><th>%</th><th>мм</th></tr>
              </thead>
              <tbody>
                {obs.map((o) => (
                  <tr key={o.id}>
                    <td>{o.city}</td>
                    <td>{new Date(o.created * 1000).toLocaleString("ru-RU")}</td>
                    <td>{o.temperature}</td><td>{o.wind_speed}</td><td>{o.pressure}</td>
                    <td>{o.humidity}</td><td>{o.precipitation}</td>
                  </tr>
                ))}
              </tbody>
            </table>
            {obs.length === 0 && <p className="sub">Пока пусто — занесите первые показания.</p>}
          </div>

          <div className="card auth-card">
            <h2>Заявка о проблеме</h2>
            <form onSubmit={submitTicket}>
              <textarea className="ticketarea" rows={4} minLength={3} maxLength={4096}
                placeholder="Опишите проблему"
                value={ticketText} onChange={(e) => setTicketText(e.target.value)} required />
              <button className="btn" type="button" onClick={doPreview}>Предпросмотр</button>
              <button className="btn primary" type="submit">Отправить</button>
            </form>
            {previewHTML && (
              <div className="md-preview" dangerouslySetInnerHTML={{ __html: previewHTML }} />
            )}
          </div>

          <div className="card auth-card">
            <h2>Мои заявки</h2>
            <form className="ticketsearch" onSubmit={doSearch}>
              <input value={query} maxLength={200} placeholder="Текст запроса"
                onChange={(e) => setQuery(e.target.value)} />
              <button className="btn" type="submit">Найти</button>
            </form>
            <ul className="tresults">
              {tickets.map((t) => (
                <li key={t.id}>
                  #{t.id} · {new Date(t.created * 1000).toLocaleString("ru-RU")} · {t.text}
                  {(t.replies || []).map((rp) => (
                    <div key={rp.id} className="treply">
                      ответ поддержки: {rp.text}
                    </div>
                  ))}
                </li>
              ))}
            </ul>
            {tickets.length === 0 && <p className="sub">Ничего не найдено</p>}
          </div>

          <div className="card auth-card">
            <h2>Шаблон рассылки</h2>
            <p className="sub">
              Собственный шаблон сводки
            </p>
            <form onSubmit={doTemplate}>
              <textarea className="ticketarea" rows={3} maxLength={4096}
                value={tpl} onChange={(e) => setTpl(e.target.value)} required />
              <button className="btn primary" type="submit">Собрать превью</button>
              <button className="btn" type="button" onClick={saveTemplate}>Сохранить</button>
            </form>
            {tplOut && <pre className="tplout">{tplOut}</pre>}
            <h3>Сохранённые шаблоны</h3>
            <ul className="tresults">
              {tpls.map((t) => (
                <li key={t.id}>
                  {new Date(t.created * 1000).toLocaleString("ru-RU")} · {t.text}{" "}
                  <button className="btn" type="button" onClick={() => setTpl(t.text)}>Открыть</button>
                </li>
              ))}
            </ul>
            {tpls.length === 0 && <p className="sub">Пока нет сохранённых шаблонов.</p>}
          </div>

          <div className="card auth-card">
            <h2>Контекст станции</h2>
            <pre id="ctx">{context}</pre>
            <form onSubmit={saveContext}>
              <textarea className="ticketarea" rows={2} maxLength={4096}
                value={context} onChange={(e) => setContext(e.target.value)} required />
              <button className="btn" type="submit">Сохранить контекст</button>
            </form>
            <button className="btn" type="button" onClick={toLogin}>Выйти</button>
          </div>
        </div>
      </div>
    </section>
  );
}
