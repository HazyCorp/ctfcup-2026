"use client";

import { useEffect, useState } from "react";
import { api } from "../../lib/api.js";
import { cities, totalStations } from "../../lib/cities.js";

export default function Cities() {
  const [live, setLive] = useState({});

  useEffect(() => {
    api("/api/feed")
      .then((r) => {
        if (r.status !== 200 || !Array.isArray(r.body)) return;
        const counts = {};
        for (const o of r.body) {
          if (!o.city) continue;
          counts[o.city] = (counts[o.city] || 0) + 1;
        }
        setLive(counts);
      })
      .catch(() => {});
  }, []);

  return (
    <>
      <section className="pagehead">
        <div className="wrap">
          <h1>Города</h1>
          <p className="sub">
            {totalStations().toLocaleString("ru-RU")} станций в{" "}
            {cities.length} городах. «В ленте» — сколько наблюдений из города
            пришло в последних партиях данных.
          </p>
        </div>
      </section>
      <section className="how">
        <div className="wrap">
          <div className="citygrid">
            {cities.map((c) => (
              <div key={c.name}>
                <b>{c.name}</b>
                <span>{c.stations} станций</span>
                <br />
                <span>в ленте: {live[c.name] || 0}</span>
              </div>
            ))}
          </div>
          <p className="sub" style={{ marginTop: 18, color: "var(--muted)" }}>
            Не видите свой город? Станцию можно завести из{" "}
            <a href="/cabinet">кабинета</a> — покрытие растёт именно так.
          </p>
        </div>
      </section>
    </>
  );
}
