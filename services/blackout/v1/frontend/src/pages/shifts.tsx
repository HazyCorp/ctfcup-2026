import { useState } from 'react';
import { useApi } from '../api';
import { District } from '../components/forms';
import { heading, Loading, OlderRecords } from '../components/page';
import { Table } from '../components/table';
import { useHistoryRows, useRows, useSave } from '../hooks/queries';
import { type Row } from '../types';
import { Badge, date, ErrorMessage, Modal } from '../ui';

export function Shifts({ can, userId }: { can: (r: string) => boolean; userId: string }) {
  const { post } = useApi();
  const q = useHistoryRows('shifts');
  const audit = useRows('audit');
  const districts = useRows('districts');
  const [creating, setCreating] = useState(false);
  const [selected, setSelected] = useState<Row>();
  const save = useSave();

  return (
    <>
      {heading(
        'Журнал и передача смены',
        (can('dispatcher') || can('senior_dispatcher')) && (
          <button className="primary" onClick={() => setCreating(true)}>
            Передать смену
          </button>
        ),
      )}
      <Loading q={q} />
      <Table
        rows={q.data?.items || []}
        columns={[
          ['summary', 'Смена'],
          ['created_at', 'Создана', (r) => date(r.created_at)],
          ['status', 'Состояние', (r) => <Badge value={r.status} />],
        ]}
        onSelect={setSelected}
      />
      <OlderRecords query={q} />
      <div className="section-heading">
        <h2>Оперативный журнал</h2>
      </div>
      <Loading q={audit} />
      <Table
        rows={audit.data?.items || []}
        columns={[
          ['created_at', 'Время', (r) => date(r.created_at)],
          [
            'entity_type',
            'Объект',
            (r) =>
              ({
                asset: 'Оборудование',
                incident: 'Авария',
                workorder: 'Наряд',
                switching: 'Переключение',
                shift: 'Смена',
                organization: 'Организация',
                membership: 'Сотрудник',
                topology: 'Схема',
                file: 'Вложение',
              })[r.entity_type as string] || r.entity_type,
          ],
          ['action', 'Действие'],
          [
            'actor_id',
            'Автор',
            (r) => (r.actor_id === userId ? 'Вы' : r.actor_id ? 'Сотрудник' : 'Система'),
          ],
        ]}
      />
      {creating && (
        <Modal title="Передать смену" close={() => setCreating(false)}>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              save.run(
                () => post('/api/shifts', Object.fromEntries(new FormData(e.currentTarget))),
                () => setCreating(false),
              );
            }}
          >
            <District districts={districts.data?.items || []} />
            <label>
              Открытые вопросы и указания
              <textarea name="summary" required />
            </label>
            <p className="muted">
              Текущие аварии, наряды и программы будут включены в снимок автоматически.
            </p>
            <ErrorMessage error={save.error} />
            <button className="primary" disabled={save.pending}>
              Сформировать передачу
            </button>
          </form>
        </Modal>
      )}
      {selected && (
        <Modal title="Передача смены" close={() => setSelected(undefined)}>
          <p>{selected.summary}</p>
          <Badge value={selected.status} />
          <h3 style={{ marginTop: 24 }}>Снимок открытых вопросов</h3>
          {Object.entries(selected.snapshot || {}).map(([k, v]) => (
            <section key={k}>
              <h3>
                {{ incidents: 'Аварии', workorders: 'Наряды', switching: 'Переключения' }[k] || k}
              </h3>
              {Array.isArray(v) ? (
                v.length ? (
                  <ul>
                    {v.map((x: Row, i: number) => (
                      <li key={x.id || i}>
                        {x.title || x.id} <Badge value={x.status} />
                      </li>
                    ))}
                  </ul>
                ) : (
                  <p className="muted">Открытых вопросов нет.</p>
                )
              ) : (
                <p>{String(v)}</p>
              )}
            </section>
          ))}
          {can('senior_dispatcher') &&
            selected.outgoing_user_id !== userId &&
            selected.status !== 'accepted' && (
              <button
                className="primary"
                disabled={save.pending}
                onClick={() =>
                  save.run(
                    () => post(`/api/shifts/${selected.id}/accept`, { version: selected.version }),
                    () => setSelected(undefined),
                  )
                }
              >
                Принять смену
              </button>
            )}
          <ErrorMessage error={save.error} />
        </Modal>
      )}
    </>
  );
}
