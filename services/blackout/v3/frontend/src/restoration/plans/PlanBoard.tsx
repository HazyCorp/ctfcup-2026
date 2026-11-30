import { useState } from 'react';
import { date, Empty } from '../../ui';
import { type Access, type Directory, type Row } from '../shared/types';
import { useArchivePage } from '../../portal/shared/queries';
import { ArchivePages } from '../../portal/shared/Loading';
import { useData } from '../shared/queries';
import { DirectoryChoices, QueryState, Status } from '../shared/presentation';
import { planner } from '../shared/permissions';
import { goPlan, quantity } from '../shared/format';
import { units } from '../shared/labels';
import { PlanForm } from './PlanForm';

export function PlanBoard({ directory, can, userId }: Access & { directory: Directory }) {
  const overview = useData('/overview');

  const [search, setSearch] = useState('');
  const [district, setDistrict] = useState('');
  const [status, setStatus] = useState('');
  const [create, setCreate] = useState(false);

  const filters = new URLSearchParams({ view: 'list', q: search, status, district_id: district });
  const query = useArchivePage('restoration/plans?' + filters);
  const rows = query.data?.items || [];
  const attention: Row[] = overview.data?.attention || [];

  return (
    <>
      <div className="restore-subheading">
        <div>
          <h2>Планы восстановления</h2>
          <p className="muted">
            От аварии до принятого результата: работы, ресурсы и решения штаба.
          </p>
        </div>

        {planner(can) && (
          <button className="primary" onClick={() => setCreate(true)}>
            Новый план
          </button>
        )}
      </div>

      {attention.length > 0 && (
        <section className="restore-attention" aria-label="Требуют внимания">
          <h3>Требуют внимания</h3>
          {attention.slice(0, 5).map((t) => (
            <div key={t.id}>
              <button className="text-button" onClick={() => goPlan(t.plan_id)}>
                {t.title}
              </button>

              <Status value={t.status} />
              <span>
                {t.block_reason ||
                  (t.status === 'review' ? 'Ожидает приёмки диспетчером' : 'Плановый срок прошёл')}
              </span>
            </div>
          ))}

          {attention.length > 5 && (
            <p className="muted">Ещё работ, требующих внимания: {attention.length - 5}</p>
          )}
        </section>
      )}

      <div className="toolbar">
        <input
          aria-label="Поиск планов"
          maxLength={200}
          placeholder="Название или цель восстановления"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
        />

        <select
          aria-label="Район планов"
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

        <select
          aria-label="Состояние планов"
          value={status}
          onChange={(e) => setStatus(e.target.value)}
        >
          <option value="">Все состояния</option>
          {Object.entries({
            draft: 'Черновик',
            submitted: 'На согласовании',
            approved: 'Согласован',
            active: 'В работе',
            completed: 'Завершён',
            cancelled: 'Отменён',
          }).map(([key, title]) => (
            <option key={key} value={key}>
              {title} ({overview.data?.counts[key] || 0})
            </option>
          ))}
        </select>
      </div>

      <DirectoryChoices directory={directory} kinds={['districts', 'members']} />
      <QueryState query={query}>
        {rows.length ? (
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>План / район</th>
                  <th>Приоритет</th>
                  <th>Состояние</th>
                  <th>Срок восстановления</th>
                  <th>Координатор</th>
                </tr>
              </thead>

              <tbody>
                {rows.map((p) => (
                  <tr key={p.id}>
                    <td>
                      <button className="text-button" onClick={() => goPlan(p.id)}>
                        {p.title}
                      </button>

                      <small className="restore-cell-note">
                        {directory.districts.find((d) => d.id === p.district_id)?.name || p.district_id}
                      </small>
                    </td>
                    <td>
                      <Status value={p.priority} />
                    </td>
                    <td>
                      <Status value={p.status} />
                    </td>
                    <td>{date(p.deadline)}</td>
                    <td>
                      {directory.members.find((m) => m.id === p.coordinator_id)?.display_name ||
                        p.coordinator_id || '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : (
          <Empty>
            {search || status || district
              ? 'Планов с такими условиями нет.'
              : 'Создайте план восстановления, добавьте работы и подготовьте ресурсы для согласования.'}
          </Empty>
        )}
      </QueryState>
      <ArchivePages query={query} label="Страницы планов" />

      {overview.data?.replenishment.length > 0 && (
        <section className="restore-section">
          <div className="restore-subheading">
            <h3>Запасы для пополнения</h3>
            <a href="#restoration/stock">Открыть склад</a>
          </div>

          <ul className="restore-replenishment">
            {overview.data?.replenishment.slice(0, 8).map((r: Row) => (
              <li key={r.warehouse_id + r.material_id}>
                <strong>{r.name}</strong>
                <span>{r.warehouse_name}</span>
                <span className="restore-shortage">
                  Свободно {quantity(r.available)} из {quantity(r.minimum_stock)} {units[r.unit]}
                </span>
              </li>
            ))}
          </ul>
        </section>
      )}

      {create && (
        <PlanForm
          directory={directory}
          userId={userId}
          close={() => setCreate(false)}
          saved={(p) => {
            setCreate(false);
            goPlan(p.id);
          }}
        />
      )}
    </>
  );
}
