import { forwardRef, useState, type InputHTMLAttributes } from 'react';
import { FieldShell } from './field';

interface TerminalPasswordProps extends InputHTMLAttributes<HTMLInputElement> {
  label: string;
  error?: string;
  hint?: string;
}

const TerminalPassword = forwardRef<HTMLInputElement, TerminalPasswordProps>(
  function TerminalPassword({ label, error, hint, required, id, ...rest }, ref) {
    const [visible, setVisible] = useState(false);
    return (
      <FieldShell label={label} error={error} hint={hint} required={required} htmlFor={id}>
        {(fieldId, describedBy) => (
          <div className="wc-password-wrap">
            <input
              ref={ref}
              id={fieldId}
              type={visible ? 'text' : 'password'}
              className="wc-input"
              required={required}
              aria-invalid={error ? 'true' : 'false'}
              aria-describedby={describedBy}
              {...rest}
            />
            <button
              type="button"
              className="wc-button wc-button-small wc-password-reveal"
              onClick={() => setVisible((value) => !value)}
              aria-pressed={visible}
            >
              {visible ? 'Hide' : 'Show'}
            </button>
          </div>
        )}
      </FieldShell>
    );
  },
);

export default TerminalPassword;
