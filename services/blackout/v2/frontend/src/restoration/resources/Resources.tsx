import { useState } from 'react';
import { date, Empty, ErrorMessage } from '../../ui';
import { type Access, type Directory, type Row } from '../shared/types';
import { useData } from '../shared/queries';
import { QueryState, Status } from '../shared/presentation';
import { resourceEditor } from '../shared/permissions';
import { units, vehicleKinds } from '../shared/labels';
import { money } from '../shared/format';
import { singular, names } from './labels';
import { ResourceForm } from './ResourceForm';

export function Resources({ directory, can }: Access & { directory: Directory }) {
  const [kind, setKind] = useState('crews');
  const [district, setDistrict] = useState('');
  const [search, setSearch] = useState('');
  const [edit, setEdit] = useState<Row | null | undefined>();

  const query = useData('/' + kind);

  const rows: Row[] = (query.data?.items || []).filter(
    (r: Row) =>
      (!district || r.district_id === district) &&
      (r.name + ' ' + (r.sku || '') + ' ' + (r.registration || ''))
        .toLowerCase()
        .includes(search.toLowerCase()),
  );
  const findDistrict = (id: string) => directory.districts.find((d) => d.id === id)?.name;
  const findMember = (id: string) =>
    directory.members.find((d) => d.id === id)?.display_name || '—';

  return (
    <>
      <div className="restore-subheading">
        <div>
          <h2>Ресурсы восстановления</h2>
          <p className="muted">Доступность бригад, техника и номенклатура района.</p>
        </div>

        {resourceEditor(can) && (
          <button className="primary" onClick={() => setEdit(null)}>
            Добавить {singular[kind]}
          </button>
        )}
      </div>

      <div className="restore-tabs" aria-label="Виды ресурсов">
        {Object.entries(names).map(([k, title]) => (
          <button
            key={k}
            aria-pressed={kind === k}
            onClick={() => {
              setKind(k);
              setSearch('');
            }}
          >
            {title}
          </button>
        ))}
      </div>

      <div className="toolbar">
        <input
          aria-label="Поиск ресурсов"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Название, артикул, госномер"
        />

        <select
          aria-label="Район ресурсов"
          value={district}
          onChange={(e) => setDistrict(e.target.value)}
        >
          <option value="">Все районы</option>
          {directory.districts.map((d) => (
            <option key={d.id} value={d.id}>
              {d.name}
            </option>
          ))}
        </select>
      </div>

      <QueryState query={query}>
        {rows.length ? (
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Ресурс</th>
                  <th>Район</th>
                  <th>
                    {kind === 'crews'
                      ? 'Состав и допуски'
                      : kind === 'vehicles'
                        ? 'Тип и осмотр'
                        : kind === 'materials'
                          ? 'Номенклатура'
                          : 'Ответственный'}
                  </th>
                  <th>Доступность</th>
                </tr>
              </thead>

              <tbody>
                {rows.map((row) => (
                  <tr key={row.id}>
                    <td>
                      {resourceEditor(can) ? (
                        <button className="text-button" onClick={() => setEdit(row)}>
                          {row.name}
                        </button>
                      ) : (
                        row.name
                      )}
                      {kind === 'warehouses' && (
                        <small className="restore-cell-note">
                          {row.address || 'Адрес не указан'}
                        </small>
                      )}
                    </td>

                    <td>{findDistrict(row.district_id)}</td>
                    <td>
                      {kind === 'crews' && (
                        <>
                          {findMember(row.leader_id)}
                          <small className="restore-cell-note">
                            {row.headcount} чел. · {row.skills.join(', ') || 'Допуски не указаны'}
                          </small>
                        </>
                      )}

                      {kind === 'vehicles' && (
                        <>
                          {vehicleKinds[row.kind]} · {row.registration}
                          <small className="restore-cell-note">
                            Техосмотр до {row.inspection_due}
                          </small>
                        </>
                      )}

                      {kind === 'materials' && (
                        <>
                          {row.sku} · {units[row.unit]}
                          <small className="restore-cell-note">
                            {money(row.unit_cost)} за единицу
                          </small>
                        </>
                      )}
                      {kind === 'warehouses' && findMember(row.keeper_id)}
                    </td>

                    <td>
                      {row.status ? (
                        <Status value={row.status} />
                      ) : (
                        <span className={'badge ' + (row.active ? 'green' : '')}>
                          {row.active ? 'Доступен' : 'Отключён'}
                        </span>
                      )}
                      {kind === 'crews' && (
                        <small className="restore-cell-note">
                          {date(row.available_from)} — {date(row.available_until)}
                        </small>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : (
          <Empty>
            Ресурсов пока нет. Добавьте {singular[kind]}, чтобы назначать их в планы восстановления.
          </Empty>
        )}
      </QueryState>

      <ErrorMessage error={query.error} />
      {edit !== undefined && (
        <ResourceForm
          key={kind + (edit?.id || 'new')}
          kind={kind}
          row={edit || undefined}
          directory={directory}
          close={() => setEdit(undefined)}
        />
      )}
    </>
  );
}
