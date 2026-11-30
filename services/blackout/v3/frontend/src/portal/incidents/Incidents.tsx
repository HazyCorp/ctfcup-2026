import { useCallback, useState, type FormEvent } from 'react';
import { useApi } from '../../api';
import { Badge, date, localDateTime, ErrorMessage, Modal } from '../../ui';
import { useArchivePage, useRows, useSave } from '../shared/queries';
import { type Row } from '../shared/types';
import { heading } from '../shared/heading';
import { ArchivePages, Loading } from '../shared/Loading';
import { Table } from '../shared/Table';
import { District, AssetSelect, MemberSelect } from '../shared/fields';
import { Attachments } from '../attachments/Attachments';

export function Incidents({ can }: { can: (r: string) => boolean }) {
  const { api } = useApi();
  const q = useArchivePage('incidents'),
    assets = useRows('assets'),
    districts = useRows('districts'),
    members = useRows('members');

  const [editing, setEditing] = useState<Row | null>();

  const save = useSave(),
    close = useCallback(() => setEditing(undefined), []);

  const writable = can('dispatcher') || can('senior_dispatcher');

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();

    const f = new FormData(e.currentTarget),
      v = Object.fromEntries(f);
    const body = {
      ...v,
      affected_consumers: Number(v.affected_consumers),
      responsible_id: v.responsible_id || null,
      expected_restoration_at: v.expected_restoration_at
        ? new Date(String(v.expected_restoration_at)).toISOString()
        : null,
      ...(editing ? { version: editing.version } : {}),
    };

    await save.run(
      () =>
        api(`/api/incidents${editing ? '/' + editing.id : ''}`, {
          method: editing ? 'PUT' : 'POST',
          body: JSON.stringify(body),
        }),
      close,
    );
  }

  return (
    <>
      {heading(
        'Аварии',
        writable && (
          <button className="primary" onClick={() => setEditing(null)}>
            Зарегистрировать аварию
          </button>
        ),
      )}

      <Loading q={q} />
      <Table
        rows={q.data?.items || []}
        columns={[
          ['title', 'Авария'],
          ['priority', 'Приоритет', (r) => <Badge value={r.priority} />],
          ['status', 'Состояние', (r) => <Badge value={r.status} />],
          ['affected_consumers', 'Потребителей'],
          ['expected_restoration_at', 'Восстановление', (r) => date(r.expected_restoration_at)],
        ]}
        onSelect={setEditing}
      />
      <ArchivePages query={q} label="Страницы аварий" />

      {editing !== undefined && (
        <Modal title={editing ? 'Карточка аварии' : 'Новая авария'} close={close}>
          <form onSubmit={submit}>
            <label>
              Название
              <input name="title" required defaultValue={editing?.title} />
            </label>

            <div className="form-grid">
              {editing ? (
                <>
                  <label>
                    Район
                    <input
                      readOnly
                      value={
                        districts.data?.items.find((d) => d.id === editing.district_id)?.name ||
                        editing.district_id
                      }
                    />
                  </label>
                  <label>
                    Оборудование
                    <input
                      readOnly
                      value={
                        assets.data?.items.find((a) => a.id === editing.asset_id)?.designation ||
                        editing.asset_id
                      }
                    />
                  </label>
                </>
              ) : (
                <>
                  <District districts={districts.data?.items || []} />
                  <AssetSelect assets={assets.data?.items || []} />
                </>
              )}
              <label>
                Приоритет
                <select name="priority" defaultValue={editing?.priority || 'normal'}>
                  {[
                    ['low', 'Низкий'],
                    ['normal', 'Обычный'],
                    ['high', 'Высокий'],
                    ['critical', 'Критический'],
                  ].map(([k, v]) => (
                    <option key={k} value={k}>
                      {v}
                    </option>
                  ))}
                </select>
              </label>

              <MemberSelect
                members={members.data?.items || []}
                name="responsible_id"
                optional
                initial={editing?.responsible_id}
              />

              <label>
                Затронуто потребителей
                <input
                  type="number"
                  min="0"
                  name="affected_consumers"
                  defaultValue={editing?.affected_consumers || 0}
                />
              </label>

              <label>
                Ожидаемое восстановление
                <input
                  type="datetime-local"
                  name="expected_restoration_at"
                  defaultValue={localDateTime(editing?.expected_restoration_at)}
                />
              </label>
            </div>

            <label>
              Описание
              <textarea name="description" defaultValue={editing?.description} />
            </label>

            {editing && (
              <label>
                Состояние
                <select name="status" defaultValue={editing.status}>
                  <option value="open">Открыта</option>
                  <option value="in_progress">В работе</option>
                  <option value="resolved">Устранена</option>
                </select>
              </label>
            )}

            <ErrorMessage error={save.error} />
            {writable && (
              <button className="primary" disabled={save.pending}>
                Сохранить аварию
              </button>
            )}
          </form>

          {editing && <Attachments owner="incident" id={editing.id} />}
        </Modal>
      )}
    </>
  );
}
