import { useState } from 'react';
import { Modal } from '../../ui';
import { type Access, type Directory, type Row } from '../shared/types';
import { Form } from '../shared/Form';
import { Select, NumberField } from '../shared/fields';
import { useData } from '../shared/queries';
import { useOperation } from '../shared/useOperation';
import { QueryState } from '../shared/presentation';
import { units } from '../shared/labels';
import { quantity } from '../shared/format';

export function StockForm({
  directory,
  initial,
  can,
  close,
}: Access & { directory: Directory; initial?: Row; close: () => void }) {
  const operation = useOperation();

  const [action, setAction] = useState('receipt');
  const [warehouse, setWarehouse] = useState(
    initial?.warehouse_id || directory.warehouses.find((w) => w.active)?.id || '',
  );

  const selected = directory.warehouses.find((w) => w.id === warehouse);
  const materials = directory.materials.filter(
    (m) => m.active && m.district_id === selected?.district_id,
  );
  const targets = directory.warehouses.filter(
    (w) => w.active && w.id !== warehouse && w.district_id === selected?.district_id,
  );

  const stock = useData('/stock?warehouse_id=' + warehouse, !!warehouse);

  async function save(v: Row) {
    const result = await operation.run('/stock', {
      ...v,
      action,
      warehouse_id: warehouse,
      quantity: Number(v.quantity),
    });

    if (result) close();
  }

  return (
    <Modal title="Складская операция" close={close}>
      <Form operation={operation} submit={save} button="Провести операцию">
        <label>
          Операция
          <select value={action} onChange={(e) => setAction(e.target.value)} name="action">
            <option value="receipt">Поступление</option>
            <option value="transfer">Перемещение между складами</option>
            {(can('org_admin') || can('senior_dispatcher')) && (
              <option value="writeoff">Списание свободного остатка</option>
            )}
          </select>
        </label>

        <Select
          label="Склад"
          name="warehouse_id"
          items={directory.warehouses.filter((w) => w.active)}
          value={warehouse}
          onChange={setWarehouse}
        />

        <Select
          key={warehouse}
          label="Материал"
          name="material_id"
          items={materials}
          value={initial?.material_id}
        />

        {action === 'transfer' && (
          <Select
            key={'target-' + warehouse}
            label="Склад получателя"
            name="destination_id"
            items={targets}
          />
        )}

        <NumberField label="Количество" name="quantity" value={1} min={0.001} step={0.001} />
        <label>
          Основание операции
          <textarea
            name="reference"
            required
            maxLength={500}
            placeholder="Номер накладной, поставщик или причина перемещения"
          />
        </label>

        {action !== 'receipt' && (
          <p className="notice">
            Зарезервированные для планов материалы недоступны для перемещения и списания.
          </p>
        )}

        <QueryState query={stock}>
          <details>
            <summary>Остатки выбранного склада</summary>
            <ul className="restore-plain-list">
              {stock.data?.items.map((r: Row) => (
                <li key={r.material_id}>
                  {r.name}: свободно {quantity(r.available)} {units[r.unit]}, резерв{' '}
                  {quantity(r.reserved)}
                </li>
              ))}
            </ul>
          </details>
        </QueryState>
      </Form>
    </Modal>
  );
}
