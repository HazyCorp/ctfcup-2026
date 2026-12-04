import { forwardRef, type SelectHTMLAttributes } from 'react';
import { FieldShell } from './field';

interface TerminalSelectProps extends SelectHTMLAttributes<HTMLSelectElement> {
  label: string;
  error?: string;
  hint?: string;
  options: ReadonlyArray<{ value: string; label: string }>;
  placeholder?: string;
}

const TerminalSelect = forwardRef<HTMLSelectElement, TerminalSelectProps>(function TerminalSelect(
  { label, error, hint, required, id, options, placeholder, ...rest },
  ref,
) {
  return (
    <FieldShell label={label} error={error} hint={hint} required={required} htmlFor={id}>
      {(fieldId, describedBy) => (
        <select
          ref={ref}
          id={fieldId}
          className="wc-select"
          required={required}
          aria-invalid={error ? 'true' : 'false'}
          aria-describedby={describedBy}
          {...rest}
        >
          {placeholder !== undefined ? <option value="">{placeholder}</option> : null}
          {options.map((option) => (
            <option key={option.value} value={option.value}>
              {option.label}
            </option>
          ))}
        </select>
      )}
    </FieldShell>
  );
});

export default TerminalSelect;
