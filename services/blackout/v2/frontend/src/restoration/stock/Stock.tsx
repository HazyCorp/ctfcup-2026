import { useState } from 'react';
import { Empty } from '../../ui';
import { type Access, type Directory, type Row } from '../shared/types';
import { useData } from '../shared/queries';
import { QueryState } from '../shared/presentation';
import { resourceEditor } from '../shared/permissions';
import { units } from '../shared/labels';
import { quantity, money } from '../shared/format';
import { Ledger } from './Ledger';
import { StockForm } from './StockForm';

export function Stock({ directory, can, userId }: Access & { directory: Directory }) {
  const [warehouse, setWarehouse] = useState('');
  const [lowOnly, setLowOnly] = useState(false);
  const [edit, setEdit] = useState<Row | null | undefined>();

  const query = useData('/stock' + (warehouse ? '?warehouse_id=' + warehouse : ''));

  const rows: Row[] = (query.data?.items || []).filter((r: Row) => !lowOnly || r.below_minimum);
  const total = rows.reduce((sum, r) => sum + Number(r.value), 0);

  return (
    <>
      <div className="restore-subheading">
        <div>
          <h2>Склад и снабжение</h2>
          <p className="muted">Физический остаток, резервы планов и свободное количество.</p>
        </div>

        {resourceEditor(can) && (
          <button className="primary" onClick={() => setEdit(null)}>
            Складская операция
          </button>
        )}
      </div>

      <div className="toolbar">
        <select
          aria-label="Фильтр по складу"
          value={warehouse}
          onChange={(e) => setWarehouse(e.target.value)}
        >
          <option value="">Все склады</option>
          {directory.warehouses.map((w) => (
            <option key={w.id} value={w.id}>
              {w.name}
            </option>
          ))}
        </select>

        <label className="checkbox">
          <input type="checkbox" checked={lowOnly} onChange={(e) => setLowOnly(e.target.checked)} />
          Ниже минимального запаса
        </label>
      </div>

      <QueryState query={query}>
        {rows.length ? (
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Материал</th>
                  <th>Склад</th>
                  <th>На складе</th>
                  <th>Резерв</th>
                  <th>Свободно</th>
                  <th>Минимум</th>
                  <th>Стоимость остатка</th>
                </tr>
              </thead>

              <tbody>
                {rows.map((r) => (
                  <tr key={r.warehouse_id + r.material_id}>
                    <td>
                      {resourceEditor(can) ? (
                        <button className="text-button" onClick={() => setEdit(r)}>
                          {r.name}
                        </button>
                      ) : (
                        r.name
                      )}

                      <small className="restore-cell-note">
                        {r.sku} · {units[r.unit]}
                      </small>
                    </td>
                    <td>{r.warehouse_name}</td>
                    <td>{quantity(r.on_hand)}</td>
                    <td>{quantity(r.reserved)}</td>
                    <td>
                      <span className={r.below_minimum ? 'restore-shortage' : 'restore-available'}>
                        {quantity(r.available)}
                      </span>
                    </td>
                    <td>{quantity(r.minimum_stock)}</td>
                    <td>{money(r.value)}</td>
                  </tr>
                ))}
              </tbody>

              <tfoot>
                <tr>
                  <td colSpan={6}>Стоимость показанных остатков</td>
                  <td>{money(total)}</td>
                </tr>
              </tfoot>
            </table>
          </div>
        ) : (
          <Empty>
            Остатков для выбранного фильтра нет. Добавьте склад и материал в разделе «Ресурсы»,
            затем оформите поступление.
          </Empty>
        )}
      </QueryState>

      <div className="restore-section">
        <Ledger />
      </div>

      {edit !== undefined && (
        <StockForm
          directory={directory}
          initial={edit || undefined}
          can={can}
          userId={userId}
          close={() => setEdit(undefined)}
        />
      )}
    </>
  );
}
