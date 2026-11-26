import { type Row } from './types';

export function District({ districts, initial }: { districts: Row[]; initial?: string }) {
  return (
    <label>
      Район
      <select name="district_id" required defaultValue={initial || districts[0]?.id}>
        <option value="">Выберите район</option>
        {districts.map((d) => (
          <option key={d.id} value={d.id}>
            {d.name}
          </option>
        ))}
      </select>
    </label>
  );
}

export function AssetSelect({
  assets,
  multiple = false,
  name = 'asset_id',
  initial,
}: {
  assets: Row[];
  multiple?: boolean;
  name?: string;
  initial?: string | string[];
}) {
  return (
    <label>
      Оборудование
      <select name={name} required multiple={multiple} defaultValue={initial}>
        <option value="" disabled>
          Выберите оборудование
        </option>

        {assets.map((a) => (
          <option key={a.id} value={a.id}>
            {a.designation}
          </option>
        ))}
      </select>
      {multiple && <small className="muted">Для нескольких объектов используйте Ctrl / ⌘.</small>}
    </label>
  );
}

export function MemberSelect({
  members,
  name = 'assignee_id',
  role,
  optional = false,
  initial,
}: {
  members: Row[];
  name?: string;
  role?: string;
  optional?: boolean;
  initial?: string;
}) {
  return (
    <label>
      {name === 'responsible_id' ? 'Ответственный' : 'Руководитель бригады'}
      <select name={name} required={!optional} defaultValue={initial || ''}>
        <option value="">{optional ? 'Не назначен' : 'Выберите сотрудника'}</option>
        {members
          .filter((m) => m.enabled !== false && (!role || m.roles.includes(role)))
          .map((m) => (
            <option key={m.id} value={m.id}>
              {m.display_name} ({m.email})
            </option>
          ))}
      </select>
    </label>
  );
}
