interface ReadOnlyFieldProps {
  label: string;
  value: string;
  secret?: boolean;
}

export default function ReadOnlyField({ label, value, secret }: ReadOnlyFieldProps) {
  return (
    <div className="wc-field">
      <span className="wc-label">{label}</span>
      <span className={`wc-readonly${secret ? ' wc-secret' : ''}`}>{value}</span>
    </div>
  );
}
