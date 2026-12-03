import { useState } from 'react';
import { date, Empty } from '../../ui';
import { type Row } from '../shared/types';

const qualities = ['good', 'uncertain', 'bad', 'invalid'];
const qualityNames = ['достоверно', 'сомнительно', 'плохое качество', 'недействительно'];
const colors = ['#246684', '#9b650f', '#a43d28', '#842f66'];

type Band = {
  first: number; last: number; low: number; high: number; value: number; rank: number;
};

// Each occupied time column retains the complete range and the worst quality.
// Empty columns stay empty, including intervals without a measurement.
function bands(rows: Row[], start: number, end: number) {
  const byTime = new Map<number, Band>();
  for (const row of rows) {
    const time = Date.parse(row.measured_at);
    const value = Number(row.value);
    const low = Number(row.min_value ?? value), high = Number(row.max_value ?? value);
    if (!Number.isFinite(time) || ![value, low, high].every(Number.isFinite)) continue;
    const column = Math.max(0, Math.min(159, Math.floor(160 * (time - start) / (end - start))));
    const known = qualities.indexOf(row.quality);
    const rank = known < 0 ? 3 : known;
    const existing = byTime.get(column);
    if (!existing) {
      byTime.set(column, { first: time, last: time, low, high, value, rank });
    } else {
      existing.first = Math.min(existing.first, time);
      existing.low = Math.min(existing.low, low);
      existing.high = Math.max(existing.high, high);
      existing.rank = Math.max(existing.rank, rank);
      if (time >= existing.last) {
        existing.last = time;
        existing.value = value;
      }
    }
  }
  return Array.from(byTime.values()).sort((a, b) => a.first - b.first);
}

export function MeasurementChart({ rows, from, to }: { rows: Row[]; from: string; to: string }) {
  const [selected, setSelected] = useState('');
  const series = new Map<string, Row[]>();
  for (const row of rows) {
    const key = JSON.stringify([row.source_id, row.unit_verified !== false ? row.unit : null]);
    const values = series.get(key);
    if (values) values.push(row);
    else series.set(key, [row]);
  }
  if (!series.size) return <Empty>В выбранном интервале измерений нет.</Empty>;

  const keys = Array.from(series.keys()).sort();
  const active = series.has(selected) ? selected : keys[0];
  const samples = series.get(active)!;
  const start = Date.parse(from), end = Date.parse(to);
  if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) return <Empty>Неизвестный интервал измерений.</Empty>;
  const points = bands(samples, start, end);
  if (!points.length) return <Empty>Нет числовых измерений в выбранном интервале.</Empty>;

  const low = Math.min(...points.map((p) => p.low)), high = Math.max(...points.map((p) => p.high));
  const scale = Math.max(Math.abs(low), Math.abs(high), Number.MIN_VALUE);
  const span = high / scale - low / scale;
  const x = (time: number) => 4 + 492 * Math.min(1, Math.max(0, (time - start) / (end - start)));
  const y = (value: number) => span ? 104 - 96 * ((value / scale - low / scale) / span) : 56;
  const label = (r: Row) => r.source_id + ' · ' +
    (r.unit_verified === false ? 'единица неизвестна' : r.unit || 'без единицы');
  const worst = Math.max(...points.map((p) => p.rank));
  const agg = samples.some((r) => r.aggregation === 'sample_mean');
  const discrete = samples[0].unit_verified !== false && samples[0].unit === 'state';
  return (
    <div>
      {keys.length > 1 ? (
        <label>Источник и единица
          <select value={active} onChange={(event) => setSelected(event.target.value)}>
            {keys.map((key) => <option key={key} value={key}>{label(series.get(key)![0])}</option>)}
          </select>
        </label>
      ) : <strong>{label(samples[0])}</strong>}
      <svg viewBox="0 0 500 120" role="img"
        aria-label={`График измерений, ${label(samples[0])}, минимум ${low}, максимум ${high}, качество: ${qualityNames[worst]}`}
        style={{ width: '100%', height: 140 }}>
        <line x1="0" x2="500" y1="112" y2="112" stroke="#dbe3e8" />
        {points.map((p) => (
          <g key={p.first} fill={colors[p.rank]} stroke={colors[p.rank]}>
            <title>{date(p.first)} · {p.low}–{p.high} · {qualityNames[p.rank]}</title>
            <line x1={x(p.last)} x2={x(p.last)} y1={y(p.low)} y2={y(p.high)} strokeWidth="2" />
            {agg && discrete ? (
              <>
                <circle cx={x(p.last)} cy={y(p.low)} r="2" />
                <circle cx={x(p.last)} cy={y(p.high)} r="2" />
              </>
            ) : <circle cx={x(p.last)} cy={y(p.value)} r="2" />}
          </g>
        ))}
      </svg>
      <small className="muted">
        {date(from)} — {date(to)} · Наблюдаемый диапазон {low}–{high} · Худшее качество: {qualityNames[worst]}.
        {agg && (discrete
          ? ' Показаны минимальное и максимальное наблюдавшиеся состояния в интервале.'
          : ' Точки показывают среднее по отсчётам, вертикали — наблюдаемый диапазон.')}
      </small>
    </div>
  );
}
