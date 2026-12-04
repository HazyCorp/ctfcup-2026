import { forwardRef, type InputHTMLAttributes } from 'react';
import { FieldShell } from './field';

interface UtcDateTimeFieldProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'type'> {
  label: string;
  error?: string;
  hint?: string;
}

/**
 * `datetime-local` input; the owning form converts the value to an
 * ISO-8601 UTC timestamp before submission.
 */
const UtcDateTimeField = forwardRef<HTMLInputElement, UtcDateTimeFieldProps>(
  function UtcDateTimeField({ label, error, hint, required, id, ...rest }, ref) {
    return (
      <FieldShell label={label} error={error} hint={hint} required={required} htmlFor={id}>
        {(fieldId, describedBy) => (
          <input
            ref={ref}
            id={fieldId}
            type="datetime-local"
            className="wc-input"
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

export default UtcDateTimeField;
