"use client";

import { useEffect, useState } from "react";
import { api } from "../../lib/api.js";
import { cities } from "../../lib/cities.js";

export default function Map() {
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

  const rows = [];
  for (let y = 40; y <= 320; y += 40) {
    rows.push(<line key={"h" + y} className="outline" x1="0" y1={y} x2="1000" y2={y} />);
  }
  const cols = [];
  for (let x = 40; x <= 960; x += 80) {
    cols.push(<line key={"v" + x} className="outline" x1={x} y1="20" x2={x} y2="320" />);
  }

  return (
    <>
      <section className="pagehead">
        <div className="wrap">
          <h1>Карта станций</h1>
          <p className="sub">
            Размер точки — число станций в городе. Наведите на точку, чтобы
            увидеть город и количество свежих наблюдений из ленты.
          </p>
        </div>
      </section>
      <section className="how">
        <div className="wrap">
          <div className="mapbox">
            <svg viewBox="0 0 1000 340" role="img" aria-label="Карта станций Wind Station">
              {rows}
              {cols}
              {cities.map((c) => (
                <g key={c.name}>
                  <circle
                    className="dot"
                    cx={c.x}
                    cy={c.y}
                    r={4 + Math.sqrt(c.stations) / 2.6}
                  >
                    <title>{c.name}: {c.stations} станций, в ленте {live[c.name] || 0}</title>
                  </circle>
                  {c.stations > 200 && (
                    <text className="lbl" x={c.x} y={c.y - 12} textAnchor="middle">
                      {c.name}
                    </text>
                  )}
                </g>
              ))}
            </svg>
          </div>
          <p className="sub" style={{ marginTop: 18, color: "var(--muted)" }}>
            Список с числами — в разделе <a href="/cities">«Города»</a>.
          </p>
        </div>
      </section>
    </>
  );
}
