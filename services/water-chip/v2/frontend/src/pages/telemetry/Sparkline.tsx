interface SparklineProps {
  values: number[];
  label: string;
  width?: number;
  height?: number;
}

/**
 * Decorative sparkline. The authoritative data is always the table next to it.
 */
export default function Sparkline({ values, label, width = 180, height = 40 }: SparklineProps) {
  if (values.length < 2) {
    return null;
  }
  const min = Math.min(...values);
  const max = Math.max(...values);
  const span = max - min || 1;
  const step = width / (values.length - 1);
  const points = values
    .map((value, index) => `${(index * step).toFixed(1)},${(height - ((value - min) / span) * (height - 4) - 2).toFixed(1)}`)
    .join(' ');
  return (
    <svg
      width={width}
      height={height}
      role="img"
      aria-label={label}
      style={{ display: 'block' }}
    >
      <polyline points={points} fill="none" stroke="var(--wc-warning)" strokeWidth="1.5" />
    </svg>
  );
}
