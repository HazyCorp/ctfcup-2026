import { useState, type FormEvent } from 'react';
import { useApi } from '../../api';
import { Badge, date, ErrorMessage, Modal } from '../../ui';
import { useRow, useRows, useSave } from '../shared/queries';
import { Loading } from '../shared/Loading';
import { Attachments } from '../attachments/Attachments';
import { type Row } from '../shared/types';

export function WorkorderDetail({
  id,
  userId,
  can,
  close,
}: {
  id: string;
  userId: string;
  can: (r: string) => boolean;
  close: () => void;
}) {
  const { post } = useApi();
  const q = useRow('workorders', id),
    files = useRows(`files?owner_type=workorder&owner_id=${id}`),
    save = useSave();

  const [action, setAction] = useState(''),
    [fileId, setFileId] = useState('');
  const [command, setCommand] = useState(() => crypto.randomUUID());

  const row = q.data;

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();

    const f = new FormData(e.currentTarget);

    await save.run(
      () =>
        post(`/api/workorders/${id}/actions`, {
          command_id: command,
          version: row!.version,
          action,
          comment: f.get('comment'),
          file_id: fileId || undefined,
        }),
      () => {
        setAction('');
        setCommand(crypto.randomUUID());
      },
    );
  }

  const operational = can('dispatcher') || can('senior_dispatcher');

  return (
    <Modal title={row?.title || 'Наряд'} close={close}>
      <Loading q={q} />
      {row && (
        <>
          <div className="actions">
            <Badge value={row.status} />
            <span className="muted">Версия {row.version}</span>
          </div>

          <p style={{ marginTop: 20 }}>{row.description}</p>
          {row.restrictions && <p className="notice">{row.restrictions}</p>}
          <p className="muted">
            Срок: {date(row.scheduled_start)} — {date(row.scheduled_end)}
          </p>

          {row.pending_command ? (
            <p role="status" className="notice">
              Действие передано в обработку. Ожидаем подтверждения.
            </p>
          ) : (
            <div className="actions">
              {row.assignee_id === userId && row.status === 'assigned' && (
                <button
                  className="primary"
                  onClick={() => {
                    setAction('accept');
                    setCommand(crypto.randomUUID());
                  }}
                >
                  Принять наряд
                </button>
              )}

              {row.assignee_id === userId && row.status === 'accepted' && (
                <button
                  className="primary"
                  onClick={() => {
                    setAction('report');
                    setCommand(crypto.randomUUID());
                  }}
                >
                  Передать отчёт
                </button>
              )}

              {operational && row.status === 'reported' && (
                <button
                  className="primary"
                  onClick={() => {
                    setAction('close');
                    setCommand(crypto.randomUUID());
                  }}
                >
                  Подтвердить восстановление
                </button>
              )}

              {operational && ['assigned', 'accepted', 'reported'].includes(row.status) && (
                <button
                  onClick={() => {
                    setAction('cancel');
                    setCommand(crypto.randomUUID());
                  }}
                >
                  Отменить наряд
                </button>
              )}
            </div>
          )}

          {action && (
            <form onSubmit={submit} style={{ marginTop: 20 }}>
              <label>
                {action === 'close'
                  ? 'Подтверждение восстановления'
                  : action === 'cancel'
                    ? 'Разбор уже выполненных действий'
                    : 'Комментарий'}

                <textarea name="comment" required={action !== 'accept'} />
              </label>

              {action === 'report' && (
                <label>
                  Файл отчёта
                  <select value={fileId} onChange={(e) => setFileId(e.target.value)} required>
                    <option value="">Сначала загрузите файл ниже</option>
                    {files.data?.items
                      .filter((f) => f.status === 'ready')
                      .map((f) => (
                        <option key={f.id} value={f.id}>
                          {f.filename}
                        </option>
                      ))}
                  </select>
                </label>
              )}

              <ErrorMessage error={save.error} />
              <button className="primary" disabled={save.pending}>
                Подтвердить действие
              </button>
            </form>
          )}

          <Attachments owner="workorder" id={id} onUploaded={(r) => setFileId(r.id)} />
          <h3 style={{ marginTop: 24 }}>История наряда</h3>
          <div className="timeline">
            {row.history?.map((h: Row, i: number) => (
              <article key={h.id || i}>
                <small>{date(h.created_at)}</small>
                <p>{h.action || h.status}</p>
              </article>
            ))}
          </div>
        </>
      )}
    </Modal>
  );
}
