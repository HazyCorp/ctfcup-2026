import { type ReactNode } from 'react';
import { Empty } from '../../ui';
import { type Row } from './types';

export function Table({
  rows,
  columns,
  onSelect,
}: {
  rows: Row[];
  columns: [string, string, ((r: Row) => ReactNode)?][];
  onSelect?: (r: Row) => void;
}) {
  if (!rows.length) return <Empty>Записей пока нет.</Empty>;

  return (
    <div className="table-wrap">
      <table>
        <thead>
          <tr>
            {columns.map(([k, t]) => (
              <th key={k}>{t}</th>
            ))}
          </tr>
        </thead>

        <tbody>
          {rows.map((r) => (
            <tr key={r.id || r.asset_id}>
              {columns.map(([k, , render], i) => (
                <td key={k}>
                  {i === 0 && onSelect ? (
                    <button className="text-button" onClick={() => onSelect(r)}>
                      {render ? render(r) : r[k]}
                    </button>
                  ) : render ? (
                    render(r)
                  ) : (
                    (r[k] ?? '—')
                  )}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
