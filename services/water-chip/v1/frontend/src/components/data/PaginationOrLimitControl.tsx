interface PaginationOrLimitControlProps {
  limit: number;
  onChange: (limit: number) => void;
  min?: number;
  max?: number;
}

export default function PaginationOrLimitControl({
  limit,
  onChange,
  min = 1,
  max = 100,
}: PaginationOrLimitControlProps) {
  return (
    <div className="wc-limit-control">
      <label htmlFor="wc-limit-input">Records per query</label>
      <input
        id="wc-limit-input"
        className="wc-input"
        type="text"
        inputMode="numeric"
        value={String(limit)}
        onChange={(event) => {
          const next = Number.parseInt(event.target.value, 10);
          if (Number.isFinite(next)) {
            onChange(Math.min(max, Math.max(min, next)));
          }
        }}
      />
      <span className="wc-faint">
        {min}–{max}
      </span>
    </div>
  );
}
