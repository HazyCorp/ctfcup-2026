import { statusTone } from '../../format';

interface EntityStatusProps {
  status: string | null | undefined;
  label?: string;
}

export default function EntityStatus({ status, label }: EntityStatusProps) {
  const text = status ?? 'UNKNOWN';
  return (
    <span className={`wc-status wc-status-${statusTone(status)}`} aria-label={label ?? `Status: ${text}`}>
      {text}
    </span>
  );
}
