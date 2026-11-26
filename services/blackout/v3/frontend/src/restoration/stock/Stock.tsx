import { useState } from 'react';
import { Empty } from '../../ui';
import { type Access, type Directory, type Row } from '../shared/types';
import { useArchivePage } from '../../portal/shared/queries';
import { ArchivePages } from '../../portal/shared/Loading';
import { DirectoryChoices, QueryState } from '../shared/presentation';
import { resourceEditor } from '../shared/permissions';
import { units } from '../shared/labels';
import { quantity, money } from '../shared/format';
import { Ledger } from './Ledger';
import { StockForm } from './StockForm';

export function Stock({ directory, can, userId }: Access & { directory: Directory }) {
  const [warehouse, setWarehouse] = useState('');
  const [lowOnly, setLowOnly] = useState(false);
  const [edit, setEdit] = useState<Row | null | undefined>();

  const filters = new URLSearchParams();
  if (warehouse) filters.set('warehouse_id', warehouse);
  if (lowOnly) filters.set('below_minimum', 'true');
  const query = useArchivePage('restoration/stock' + (filters.size ? '?' + filters : ''));
  const rows = query.data?.items || [];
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

      <DirectoryChoices directory={directory} kinds={['warehouses']} />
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
                      {resourceEditor(can) && r.material_active && r.warehouse_active ? (
                        <button className="text-button" onClick={() => setEdit(r)}>
                          {r.name}
                        </button>
                      ) : (
                        r.name
                      )}

                      <small className="restore-cell-note">
                        {r.sku} · {units[r.unit]}{!r.material_active && ' · материал отключён'}
                      </small>
                    </td>
                    <td>{r.warehouse_name}{!r.warehouse_active && ' · склад отключён'}</td>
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
      <ArchivePages query={query} label="Страницы остатков" chronological={false} />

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
