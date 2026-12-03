import { useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { Attachments } from '../components/attachments';
import { ArchivePages, Loading } from '../components/page';
import { useDocumentAction } from '../hooks/document-action';
import { useArchivePage, useRows, useSave } from '../hooks/queries';
import { type Row } from '../types';
import { Badge, date, ErrorMessage, label, Modal } from '../ui';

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
  const q = useArchivePage<Row>(`workorders/${id}`, 5000);
  const files = useArchivePage(`files?owner_type=workorder&owner_id=${id}&status=ready`);
  const save = useSave();
  const [fileId, setFileId] = useState('');
  const assets = useRows('assets');
  const row = q.data;
  const { confirmation, stale, choose, clear } = useDocumentAction(q.isError ? undefined : row);

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!confirmation || stale || save.pending) return;
    const f = new FormData(e.currentTarget);

    await save.run(
      () =>
        post(`/api/workorders/${confirmation.document.id}/actions`, {
          command_id: confirmation.command,
          version: confirmation.document.version,
          action: confirmation.action,
          comment: f.get('comment'),
          file_id: confirmation.action === 'report' ? fileId || undefined : undefined,
        }),
      () => {
        clear();
        setFileId('');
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
          <p>
            Оборудование:{' '}
            {(row.asset_ids || [])
              .map((id: string) => assets.data?.items.find((a) => a.id === id)?.designation || id)
              .join(', ')}
          </p>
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
                  disabled={save.pending}
                  onClick={() => choose('accept')}
                >
                  Принять наряд
                </button>
              )}
              {row.assignee_id === userId && row.status === 'accepted' && (
                <button
                  className="primary"
                  disabled={save.pending}
                  onClick={() => {
                    if (stale) setFileId('');
                    choose('report');
                  }}
                >
                  Передать отчёт
                </button>
              )}
              {operational && row.status === 'reported' && (
                <button className="primary" disabled={save.pending} onClick={() => choose('close')}>
                  Подтвердить восстановление
                </button>
              )}
              {operational && ['assigned', 'accepted', 'reported'].includes(row.status) && (
                <button disabled={save.pending} onClick={() => choose('cancel')}>
                  Отменить наряд
                </button>
              )}
            </div>
          )}
          {stale && (
            <p role="alert">
              Документ изменился. Проверьте текущее состояние и выберите действие заново.
            </p>
          )}
          {confirmation && !stale && (
            <form key={confirmation.command} onSubmit={submit} style={{ marginTop: 20 }}>
              <label>
                {confirmation.action === 'close'
                  ? 'Подтверждение восстановления'
                  : confirmation.action === 'cancel'
                    ? 'Разбор уже выполненных действий'
                    : 'Комментарий'}
                <textarea name="comment" required={confirmation.action !== 'accept'} />
              </label>
              {confirmation.action === 'report' && (
                <>
                  <label>
                    Файл отчёта
                    <select value={fileId} onChange={(e) => setFileId(e.target.value)} required>
                      <option value="">Сначала загрузите файл ниже</option>
                      {fileId && !files.data?.items.some((f) => f.id === fileId) && (
                        <option value={fileId}>Выбранный файл · {fileId}</option>
                      )}
                      {files.data?.items.map((f) => (
                        <option key={f.id} value={f.id}>
                          {f.filename}
                        </option>
                      ))}
                    </select>
                  </label>
                  <ErrorMessage error={files.error} />
                  <ArchivePages query={files} label="Страницы файлов отчёта" />
                </>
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
            {row.history?.map((h: Row) => (
              <article key={h.id}>
                <small>{date(h.created_at)}</small>
                <p>
                  {h.activity_id?.includes('/reminder/')
                    ? 'Напоминание · ' + label(h.to_status)
                    : label(h.from_status) + ' → ' + label(h.to_status)}
                </p>
              </article>
            ))}
          </div>
          <ArchivePages query={q} label="Страницы истории наряда" />
        </>
      )}
    </Modal>
  );
}
