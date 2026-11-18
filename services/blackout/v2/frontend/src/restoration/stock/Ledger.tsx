import { useState } from 'react';
import { date, Empty } from '../../ui';
import { type Row } from '../shared/types';
import { useData } from '../shared/queries';
import { QueryState } from '../shared/presentation';
import { units, ledgerNames } from '../shared/labels';
import { quantity } from '../shared/format';

export function Ledger({ planId }: { planId?: string }) {
  const [cursor, setCursor] = useState('');
  const [history, setHistory] = useState<string[]>([]);

  const path = '/ledger?' + (planId ? 'plan_id=' + planId + '&' : '') + cursor;

  const query = useData(path);

  const next = query.data?.next;

  return (
    <section>
      <div className="restore-subheading">
        <h3>Журнал движения материалов</h3>
        <span className="muted">Последние операции первыми</span>
      </div>

      <QueryState query={query}>
        {query.data?.items.length ? (
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Когда / кто</th>
                  <th>Операция</th>
                  <th>Материал / склад</th>
                  <th>Количество</th>
                  <th>Остаток / резерв после</th>
                  <th>Основание</th>
                </tr>
              </thead>

              <tbody>
                {query.data.items.map((r: Row) => (
                  <tr key={r.id}>
                    <td>
                      {date(r.created_at)}
                      <small className="restore-cell-note">{r.actor_name}</small>
                    </td>
                    <td>
                      {ledgerNames[r.kind]}
                      {r.peer_warehouse_id && (
                        <small className="restore-cell-note">
                          {r.kind === 'transfer_out' ? 'Куда' : 'Откуда'} · {r.peer_warehouse_name}
                          {r.peer_labels_from_directory && ' · текущий справочник'}
                        </small>
                      )}
                    </td>
                    <td>
                      {r.material_name}
                      <small className="restore-cell-note">
                        {r.sku} · {r.warehouse_name}{r.labels_from_directory && ' · текущий справочник'}
                      </small>
                    </td>
                    <td>
                      {quantity(r.quantity)} {units[r.unit]}
                    </td>
                    <td>
                      {quantity(r.balance_after)} / {quantity(r.reserved_after)}
                    </td>
                    <td className="restore-wrap-cell">
                      {r.reference}
                      {r.plan_id && <small className="restore-cell-note"><a href={'#restoration/plan/' + r.plan_id}>План {r.plan_id}</a></small>}
                      {r.task_id && <small className="restore-cell-note">Работа {r.task_id}</small>}
                      {r.peer_warehouse_id && <small className="restore-cell-note">Перемещение {r.operation_id}</small>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : (
          <Empty>Движений материалов ещё не было.</Empty>
        )}
      </QueryState>

      <div className="restore-pagination">
        <button
          disabled={!history.length}
          onClick={() => {
            setCursor(history.at(-1) || '');
            setHistory(history.slice(0, -1));
          }}
        >
          Назад
        </button>

        <span>Страница {history.length + 1}</span>
        <button
          disabled={!next}
          onClick={() => {
            setHistory([...history, cursor]);
            setCursor(new URLSearchParams(next).toString());
          }}
        >
          Ранее
        </button>
      </div>
    </section>
  );
}
