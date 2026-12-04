import { useId, type ReactNode } from 'react';

interface FieldShellProps {
  label: string;
  error?: string;
  hint?: string;
  required?: boolean;
  htmlFor?: string;
  children: (id: string, describedBy: string | undefined) => ReactNode;
}

export function FieldShell({ label, error, hint, required, htmlFor, children }: FieldShellProps) {
  const autoId = useId();
  const id = htmlFor ?? autoId;
  const errorId = `${id}-error`;
  const hintId = `${id}-hint`;
  const describedBy = [error ? errorId : null, hint ? hintId : null].filter(Boolean).join(' ') || undefined;
  return (
    <div className="wc-field">
      <label className="wc-label" htmlFor={id}>
        {label}
        {required ? <span className="wc-required"> *</span> : null}
      </label>
      {children(id, describedBy)}
      {error ? (
        <div className="wc-field-error" id={errorId} role="alert">
          {error}
        </div>
      ) : null}
      {hint ? (
        <div className="wc-field-hint" id={hintId}>
          {hint}
        </div>
      ) : null}
    </div>
  );
}
