import { localDateTime } from '../../ui';
import { type Row } from './types';

export function Select({
  label,
  name,
  items,
  value,
  optional = false,
  onChange,
  required = true,
  disabled = false,
}: {
  label: string;
  name: string;
  items: Row[];
  value?: string;
  optional?: boolean;
  onChange?: (id: string) => void;
  required?: boolean;
  disabled?: boolean;
}) {
  return (
    <label>
      {label}
      <select
        name={name}
        defaultValue={onChange ? undefined : value || ''}
        value={onChange ? value || '' : undefined}
        onChange={(e) => onChange?.(e.target.value)}
        required={required && !optional}
        disabled={disabled}
      >
        <option value="">{optional ? 'Не выбрано' : 'Выберите…'}</option>
        {value && !items.some((item) => item.id === value) && <option value={value}>{value}</option>}
        {items.map((item) => (
          <option key={item.id} value={item.id}>
            {item.name || item.display_name || item.designation || item.title || item.id}
          </option>
        ))}
      </select>
    </label>
  );
}

export function NumberField({
  label,
  name,
  value = 0,
  min = 0,
  max = 100000000,
  step = 1,
}: {
  label: string;
  name: string;
  value?: number;
  min?: number;
  max?: number;
  step?: number;
}) {
  return (
    <label>
      {label}
      <input
        name={name}
        type="number"
        defaultValue={value}
        required
        min={min}
        max={max}
        step={step}
      />
    </label>
  );
}

export function TimeField({ label, name, value }: { label: string; name: string; value: string }) {
  return (
    <label>
      {label}
      <input name={name} type="datetime-local" required defaultValue={localDateTime(value)} />
    </label>
  );
}
