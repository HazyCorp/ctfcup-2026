import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { useApi } from '../../api';
import { Badge, date, ErrorMessage, Modal } from '../../ui';
import { useArchivePage, useHistoryRows, useRows, useSave } from '../shared/queries';
import { type Row } from '../shared/types';
import { heading } from '../shared/heading';
import { ArchivePages, Loading, OlderRecords } from '../shared/Loading';
import { Table } from '../shared/Table';
import { District } from '../shared/fields';

export function Shifts({ can, userId }: { can: (r: string) => boolean; userId: string }) {
  const { post } = useApi();
  const q = useHistoryRows('shifts'),
    audit = useArchivePage('audit'),
    districts = useRows('districts');

  const [creating, setCreating] = useState(false),
    [selected, setSelected] = useState<Row>();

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
          ['summary', 'Смена', (r) => r.summary + (r.summary_truncated ? '…' : '')],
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
          [
            'action', 'Действие', (r) => (
              <>
                {r.action}
                {r.details?.command_id && (
                  <div className="muted">
                    Полномочия проверены{' '}
                    {r.details.authorization_checked_at ? (
                      <time dateTime={r.details.authorization_checked_at} title={r.details.authorization_checked_at}>
                        {new Date(r.details.authorization_checked_at).toLocaleString('ru-RU')}
                      </time>
                    ) : '· время неизвестно'}
                    {r.details.applied_at && (
                      <div>
                        Решение исполнителя{' '}
                        <time dateTime={r.details.applied_at} title={r.details.applied_at}>
                          {new Date(r.details.applied_at).toLocaleString('ru-RU')}
                        </time>
                      </div>
                    )}
                  </div>
                )}
              </>
            ),
          ],
          [
            'actor_id',
            'Автор',
            (r) => r.actor_id === userId ? 'Вы'
              : r.actor_id ? r.actor_id
              : r.details?.actor_kind === 'code_holder' ? 'Предъявитель кода восстановления' : 'Система',
          ],
        ]}
      />
      <ArchivePages query={audit} label="Страницы оперативного журнала" />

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
        <ShiftDetail
          key={selected.id}
          id={selected.id}
          userId={userId}
          canAccept={can('senior_dispatcher')}
          close={() => setSelected(undefined)}
        />
      )}
    </>
  );
}

function ShiftDetail({
  id,
  userId,
  canAccept,
  close,
}: {
  id: string;
  userId: string;
  canAccept: boolean;
  close: () => void;
}) {
  const { api, post, organizationId } = useApi();
  const save = useSave();
  const [cursors, setCursors] = useState(['']);
  const cursor = cursors[cursors.length - 1];
  const query = useQuery({
    queryKey: [organizationId, 'shifts', id, cursor],
    queryFn: () =>
      api<Row>(
        `/api/shifts/${id}?${new URLSearchParams({ limit: '50', ...(cursor && { cursor }) })}`,
      ),
  });
  const shift = query.data;
  return (
    <Modal title="Передача смены" close={close}>
      <Loading q={query} />
      {shift && (
        <>
          <p>{shift.summary}</p>
          <Badge value={shift.status} />
          <h3>Снимок открытых вопросов</h3>
          {Object.entries(shift.snapshot as Record<string, Row[]>).map(
            ([kind, items]) =>
              items.length > 0 && (
                <section key={kind}>
                  <h3>
                    {{ incidents: 'Аварии', workorders: 'Наряды', switching: 'Переключения' }[
                      kind
                    ] || kind}
                  </h3>
                  <ul>
                    {items.map((item) => (
                      <li key={item.id}>
                        {item.title} <Badge value={item.status} />
                      </li>
                    ))}
                  </ul>
                </section>
              ),
          )}
          {Object.values(shift.snapshot as Record<string, Row[]>).every(
            (items) => !items.length,
          ) && <p className="muted">Открытых вопросов нет.</p>}
          {shift.next_cursor && (
            <button onClick={() => setCursors([...cursors, shift.next_cursor])}>
              Следующие документы
            </button>
          )}
          {canAccept && shift.outgoing_user_id !== userId && shift.status !== 'accepted' && (
            <button
              className="primary"
              disabled={save.pending}
              onClick={() =>
                save.run(() => post(`/api/shifts/${id}/accept`, { version: shift.version }), close)
              }
            >
              Принять смену
            </button>
          )}
        </>
      )}
      {cursor && (
        <button onClick={() => setCursors(cursors.slice(0, -1))}>Предыдущие документы</button>
      )}
      <ErrorMessage error={save.error} />
    </Modal>
  );
}
