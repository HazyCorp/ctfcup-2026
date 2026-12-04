import { forwardRef, type TextareaHTMLAttributes } from 'react';
import { FieldShell } from './field';

interface TerminalTextareaProps extends TextareaHTMLAttributes<HTMLTextAreaElement> {
  label: string;
  error?: string;
  hint?: string;
}

const TerminalTextarea = forwardRef<HTMLTextAreaElement, TerminalTextareaProps>(
  function TerminalTextarea({ label, error, hint, required, id, ...rest }, ref) {
    return (
      <FieldShell label={label} error={error} hint={hint} required={required} htmlFor={id}>
        {(fieldId, describedBy) => (
          <textarea
            ref={ref}
            id={fieldId}
            className="wc-textarea"
            required={required}
            aria-invalid={error ? 'true' : 'false'}
            aria-describedby={describedBy}
            {...rest}
          />
        )}
      </FieldShell>
    );
  },
);

export default TerminalTextarea;
