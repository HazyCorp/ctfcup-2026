import { forwardRef, type InputHTMLAttributes } from 'react';
import { FieldShell } from './field';

interface TerminalInputProps extends InputHTMLAttributes<HTMLInputElement> {
  label: string;
  error?: string;
  hint?: string;
}

const TerminalInput = forwardRef<HTMLInputElement, TerminalInputProps>(function TerminalInput(
  { label, error, hint, required, id, ...rest },
  ref,
) {
  return (
    <FieldShell label={label} error={error} hint={hint} required={required} htmlFor={id}>
      {(fieldId, describedBy) => (
        <input
          ref={ref}
          id={fieldId}
          className="wc-input"
          required={required}
          aria-invalid={error ? 'true' : 'false'}
          aria-describedby={describedBy}
          {...rest}
        />
      )}
    </FieldShell>
  );
});

export default TerminalInput;
