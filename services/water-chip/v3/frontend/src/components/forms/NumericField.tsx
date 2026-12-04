import { forwardRef, type InputHTMLAttributes } from 'react';
import { FieldShell } from './field';

interface NumericFieldProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'type' | 'inputMode'> {
  label: string;
  error?: string;
  hint?: string;
  integer?: boolean;
}

/**
 * Text-based numeric input: keeps user text verbatim so server-side
 * validation messages stay meaningful and no silent coercion happens.
 */
const NumericField = forwardRef<HTMLInputElement, NumericFieldProps>(function NumericField(
  { label, error, hint, required, id, integer, ...rest },
  ref,
) {
  return (
    <FieldShell label={label} error={error} hint={hint} required={required} htmlFor={id}>
      {(fieldId, describedBy) => (
        <input
          ref={ref}
          id={fieldId}
          type="text"
          inputMode={integer ? 'numeric' : 'decimal'}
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

export default NumericField;
