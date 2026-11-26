import { useState } from 'react';
import { DirectoryChoices } from '../shared/presentation';
import { Modal } from '../../ui';
import { type Directory, type Row } from '../shared/types';
import { Form } from '../shared/Form';
import { Select, NumberField, TimeField } from '../shared/fields';
import { useOperation } from '../shared/useOperation';
import { units, vehicleKinds } from '../shared/labels';
import { lines, iso, after } from '../shared/format';
import { singular } from './labels';

export function ResourceForm({
  kind,
  row,
  directory,
  close,
}: {
  kind: string;
  row?: Row;
  directory: Directory;
  close: () => void;
}) {
  const operation = useOperation();

  const [districtId, setDistrictId] = useState(
    row?.district_id || directory.districts[0]?.id || '',
  );

  const members = directory.members.filter(
    (m) => m.enabled !== false && (m.all_districts || m.district_ids?.includes(districtId)),
  );
  const crewLeads = members.filter((m) => m.roles?.includes('crew_lead'));

  async function save(v: Row) {
    const body: Row = { ...v, district_id: districtId, version: row?.version };

    if (kind === 'crews')
      Object.assign(body, {
        headcount: Number(v.headcount),
        skills: lines(v.skills),
        available_from: iso(v.available_from),
        available_until: iso(v.available_until),
      });

    if (kind === 'vehicles') body.capacity = Number(v.capacity);
    if (kind === 'materials')
      Object.assign(body, {
        minimum_stock: Number(v.minimum_stock),
        unit_cost: Number(v.unit_cost),
        active: v.active === 'true',
      });

    if (kind === 'warehouses') body.active = v.active === 'true';
    if (await operation.run('/' + kind + (row ? '/' + row.id : ''), body, row ? 'PUT' : 'POST'))
      close();
  }

  return (
    <Modal title={(row ? 'Изменить ' : 'Добавить ') + singular[kind]} close={close}>
      <Form operation={operation} submit={save} button="Сохранить ресурс">
        <DirectoryChoices directory={directory} kinds={['districts', 'members']} />
        <Select
          label="Район"
          name="district_id"
          items={directory.districts}
          value={districtId}
          onChange={setDistrictId}
          disabled={!!row}
        />

        <label>
          Название
          <input name="name" defaultValue={row?.name} maxLength={160} required />
        </label>

        {kind === 'crews' && (
          <>
            <Select
              label="Руководитель бригады"
              name="leader_id"
              items={crewLeads}
              value={row?.leader_id}
            />

            {crewLeads.length === 0 && (
              <p className="notice">
                В разделе «Сотрудники и районы» назначьте сотруднику роль руководителя бригады и
                доступ к этому району.
              </p>
            )}

            <NumberField
              label="Численность"
              name="headcount"
              value={row?.headcount || 3}
              min={1}
              max={100}
            />

            <label>
              Допуски, по одному в строке
              <textarea
                name="skills"
                defaultValue={row?.skills?.join('\n')}
                placeholder={'10 кВ\nРаботы на высоте'}
              />
            </label>

            <div className="form-grid">
              <TimeField
                label="Доступна с"
                name="available_from"
                value={row?.available_from || after(-60)}
              />
              <TimeField
                label="Доступна до"
                name="available_until"
                value={row?.available_until || after(1440 * 30)}
              />
            </div>

            <label>
              Состояние
              <select name="status" defaultValue={row?.status || 'ready'}>
                <option value="ready">Готова</option>
                <option value="unavailable">Недоступна</option>
                <option value="retired">Выведена</option>
              </select>
            </label>
            <label>
              Примечания
              <textarea name="notes" defaultValue={row?.notes} maxLength={4000} />
            </label>
          </>
        )}

        {kind === 'vehicles' && (
          <>
            <div className="form-grid">
              <label>
                Госномер
                <input
                  name="registration"
                  defaultValue={row?.registration}
                  required
                  maxLength={40}
                />
              </label>

              <label>
                Тип техники
                <select name="kind" defaultValue={row?.kind || 'transport'}>
                  {Object.entries(vehicleKinds).map(([k, v]) => (
                    <option value={k} key={k}>
                      {v}
                    </option>
                  ))}
                </select>
              </label>
            </div>

            <NumberField
              label="Грузоподъёмность, т"
              name="capacity"
              value={row?.capacity || 0}
              step={0.001}
              max={1000000}
            />

            <label>
              Техосмотр действует до
              <input
                name="inspection_due"
                type="date"
                defaultValue={row?.inspection_due || after(1440 * 180).slice(0, 10)}
                required
              />
            </label>

            <label>
              Состояние
              <select name="status" defaultValue={row?.status || 'ready'}>
                <option value="ready">Готова</option>
                <option value="maintenance">На обслуживании</option>
                <option value="retired">Выведена</option>
              </select>
            </label>
            <label>
              Примечания
              <textarea name="notes" defaultValue={row?.notes} maxLength={4000} />
            </label>
          </>
        )}

        {kind === 'materials' && (
          <>
            <label>
              Артикул
              <input name="sku" defaultValue={row?.sku} required maxLength={60} />
            </label>
            <label>
              Единица измерения
              <select name="unit" defaultValue={row?.unit || 'piece'}>
                {Object.entries(units).map(([k, v]) => (
                  <option value={k} key={k}>
                    {v}
                  </option>
                ))}
              </select>
            </label>

            <div className="form-grid">
              <NumberField
                label="Минимальный свободный остаток"
                name="minimum_stock"
                value={row?.minimum_stock || 0}
                step={0.001}
              />
              <NumberField
                label="Цена за единицу, ₽"
                name="unit_cost"
                value={row?.unit_cost || 0}
                step={0.01}
              />
            </div>

            {row && (
              <p className="muted">
                Единица измерения после создания фиксируется. Цена уже включённых в планы материалов
                сохраняется в расчёте работ.
              </p>
            )}
          </>
        )}

        {kind === 'warehouses' && (
          <>
            <label>
              Адрес
              <input name="address" defaultValue={row?.address} maxLength={500} />
            </label>

            <Select
              label="Ответственный за склад"
              name="keeper_id"
              items={members}
              value={row?.keeper_id}
            />
          </>
        )}

        {['warehouses', 'materials'].includes(kind) && (
          <label>
            Использование
            <select name="active" defaultValue={String(row?.active ?? true)}>
              <option value="true">Доступен</option>
              <option value="false">Отключён</option>
            </select>
          </label>
        )}
      </Form>
    </Modal>
  );
}
