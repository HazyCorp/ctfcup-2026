import { forwardRef, type InputHTMLAttributes } from 'react';

interface TerminalRadioGroupProps {
  label: string;
  name: string;
  options: ReadonlyArray<{ value: string; label: string }>;
  value?: string;
  onChange?: (value: string) => void;
  error?: string;
  hint?: string;
}

export default function TerminalRadioGroup({
  label,
  name,
  options,
  value,
  onChange,
  error,
  hint,
}: TerminalRadioGroupProps) {
  const errorId = `${name}-error`;
  return (
    <div className="wc-field">
      <span className="wc-label" id={`${name}-label`}>
        {label}
      </span>
      <div className="wc-radio-group" role="radiogroup" aria-labelledby={`${name}-label`}>
        {options.map((option) => (
          <label key={option.value} className="wc-radio">
            <RadioInput
              name={name}
              value={option.value}
              checked={value === option.value}
              onChange={onChange}
              error={error}
              describedBy={error ? errorId : undefined}
            />
            {option.label}
          </label>
        ))}
      </div>
      {error ? (
        <div className="wc-field-error" id={errorId} role="alert">
          {error}
        </div>
      ) : null}
      {hint ? <div className="wc-field-hint">{hint}</div> : null}
    </div>
  );
}

interface RadioInputProps extends Omit<InputHTMLAttributes<HTMLInputElement>, 'onChange'> {
  onChange?: (value: string) => void;
  error?: string;
  describedBy?: string;
}

const RadioInput = forwardRef<HTMLInputElement, RadioInputProps>(function RadioInput(
  { onChange, error, describedBy, value, ...rest },
  ref,
) {
  return (
    <input
      ref={ref}
      type="radio"
      value={value}
      aria-invalid={error ? 'true' : 'false'}
      aria-describedby={describedBy}
      onChange={() => onChange?.(String(value))}
      {...rest}
    />
  );
});
