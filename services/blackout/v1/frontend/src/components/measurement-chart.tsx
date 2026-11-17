import { type Row } from '../types';
import { Empty, date } from '../ui';

export function MeasurementChart({ rows }: { rows: Row[] }) {
  if (!rows.length) return <Empty>Измерения ещё не поступали.</Empty>;

  const chronological = rows.slice().reverse();
  const stride = Math.max(1, Math.ceil(chronological.length / 100));
  const values = chronological.filter((_, i) => i % stride === 0 || i === chronological.length - 1);
  const nums = values.map((x) => Number(x.value));
  const lo = Math.min(...nums);
  const hi = Math.max(...nums);
  const span = hi - lo || 1;

  return (
    <div>
      <svg
        viewBox="0 0 500 120"
        role="img"
        aria-label={`График измерений, минимум ${lo}, максимум ${hi}`}
        style={{ width: '100%', height: 140 }}
      >
        <path
          d={`M ${values.map((v, i) => `${(i * 500) / Math.max(1, values.length - 1)},${100 - ((Number(v.value) - lo) * 90) / span}`).join(' L ')}`}
          fill="none"
          stroke="#246684"
          strokeWidth="2"
        />
        <line x1="0" x2="500" y1="110" y2="110" stroke="#dbe3e8" />
      </svg>
      <small className="muted">
        {date(values[0]?.measured_at)} — {date(values.at(-1)?.measured_at)}; {lo}–{hi}{' '}
        {values[0]?.unit}
      </small>
    </div>
  );
}
