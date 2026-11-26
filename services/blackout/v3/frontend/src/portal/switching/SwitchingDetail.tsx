import { useApi } from '../../api';
import { Badge, ErrorMessage, Modal } from '../../ui';
import { useDocumentAction } from '../shared/document-action';
import { useRow, useRows, useSave } from '../shared/queries';
import { Loading } from '../shared/Loading';
import { type Row } from '../shared/types';

export function SwitchingDetail({
  id,
  userId,
  can,
  close,
  edit,
}: {
  id: string;
  userId: string;
  can: (r: string) => boolean;
  close: () => void;
  edit: (r: Row) => void;
}) {
  const { post } = useApi();
  const q = useRow('switching', id),
    assets = useRows('assets'),
    save = useSave();

  const row = q.data;
  const { confirmation, stale, choose, clear } = useDocumentAction(q.isError ? undefined : row);
  const confirmedAsset =
    confirmation?.document.steps?.[confirmation.document.current_step]?.asset_id;
  const operational = can('dispatcher') || can('senior_dispatcher');

  return (
    <Modal title={row?.title || 'Программа'} close={close}>
      <Loading q={q} />
      {row && (
        <>
          <div className="actions">
            <Badge value={row.status} />
            <span>Версия {row.version}</span>
          </div>

          <ol className="steps">
            {row.steps?.map((s: Row, i: number) => (
              <li key={i}>
                <strong>
                  {s.action === 'open' ? 'Отключить' : 'Включить'}{' '}
                  {assets.data?.items.find((a) => a.id === s.asset_id)?.designation || s.asset_id}
                </strong>

                <p className="muted">Условие: {s.condition}</p>
                {row.status === 'running' && i === row.current_step && <strong>Текущий шаг</strong>}
                {i < (row.current_step || 0) && <Badge value="completed" />}
              </li>
            ))}
          </ol>

          {row.pending_command ? (
            <p className="notice">Действие ожидает подтверждения процесса.</p>
          ) : (
            <div className="actions">
              {operational && ['draft', 'approved'].includes(row.status) && (
                <button onClick={() => edit(row)}>Изменить программу</button>
              )}
              {can('senior_dispatcher') && row.author_id !== userId && row.status === 'draft' && (
                <button
                  className="primary"
                  disabled={save.pending}
                  onClick={() =>
                    save.run(() => post(`/api/switching/${id}/approve`, { version: row.version }))
                  }
                >
                  Согласовать версию {row.version}
                </button>
              )}

              {operational && row.status === 'approved' && (
                <button className="primary" disabled={save.pending} onClick={() => choose('start')}>
                  Начать выполнение
                </button>
              )}

              {operational && row.status === 'running' && (
                <button
                  className="primary"
                  disabled={save.pending}
                  onClick={() => choose('confirm_step')}
                >
                  Подтвердить следующий шаг
                </button>
              )}

              {operational && ['running', 'approved'].includes(row.status) && (
                <button disabled={save.pending} onClick={() => choose('cancel')}>
                  Отменить выполнение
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
            <form
              key={confirmation.command}
              style={{ marginTop: 20 }}
              onSubmit={(e) => {
                e.preventDefault();
                if (stale || save.pending) return;

                const f = new FormData(e.currentTarget);

                save.run(
                  () =>
                    post(`/api/switching/${confirmation.document.id}/actions`, {
                      command_id: confirmation.command,
                      version: confirmation.document.version,
                      action: confirmation.action,
                      comment: f.get('comment'),
                      ...(confirmation.action === 'confirm_step'
                        ? {
                            conditions_confirmed: f.get('conditions_confirmed') === 'on',
                            observed_state: f.get('observed_state'),
                          }
                        : {}),
                    }),
                  clear,
                );
              }}
            >
              {confirmation.action === 'confirm_step' && (
                <>
                  <p>
                    Шаг {confirmation.document.current_step + 1} —{' '}
                    {assets.data?.items.find((a) => a.id === confirmedAsset)?.designation ||
                      confirmedAsset}
                  </p>
                  <label className="checkbox">
                    <input type="checkbox" name="conditions_confirmed" required />
                    Условия выполнения проверены
                  </label>
                  <label>
                    Наблюдаемое положение
                    <select name="observed_state" required>
                      <option value="">Выберите подтверждённое положение</option>
                      <option value="open">Отключено</option>
                      <option value="close">Включено</option>
                    </select>
                  </label>
                </>
              )}

              <label>
                {confirmation.action === 'confirm_step'
                  ? 'Наблюдение оператора и проверенные условия'
                  : confirmation.action === 'cancel'
                    ? 'Разбор выполненных действий'
                    : 'Основание'}

                <textarea name="comment" required={confirmation.action !== 'start'} />
              </label>

              <button className="primary" disabled={save.pending}>
                Подтвердить действие
              </button>
            </form>
          )}

          <ErrorMessage error={save.error} />
        </>
      )}
    </Modal>
  );
}
