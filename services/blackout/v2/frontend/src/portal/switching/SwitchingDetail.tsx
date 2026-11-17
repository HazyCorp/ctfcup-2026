import { useState } from 'react';
import { useApi } from '../../api';
import { Badge, ErrorMessage, Modal } from '../../ui';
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

  const [action, setAction] = useState(''),
    [command, setCommand] = useState(() => crypto.randomUUID());

  const row = q.data,
    operational = can('dispatcher') || can('senior_dispatcher');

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
                  {assets.data?.items.find((a) => a.id === s.asset_id)?.designation}
                </strong>

                <p className="muted">Условие: {s.condition}</p>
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
                <button
                  className="primary"
                  onClick={() => {
                    setAction('start');
                    setCommand(crypto.randomUUID());
                  }}
                >
                  Начать выполнение
                </button>
              )}

              {operational && row.status === 'running' && (
                <button
                  className="primary"
                  onClick={() => {
                    setAction('confirm_step');
                    setCommand(crypto.randomUUID());
                  }}
                >
                  Подтвердить следующий шаг
                </button>
              )}

              {operational && ['running', 'approved'].includes(row.status) && (
                <button
                  onClick={() => {
                    setAction('cancel');
                    setCommand(crypto.randomUUID());
                  }}
                >
                  Отменить выполнение
                </button>
              )}
            </div>
          )}

          {action && (
            <form
              style={{ marginTop: 20 }}
              onSubmit={(e) => {
                e.preventDefault();

                const f = new FormData(e.currentTarget);

                save.run(
                  () =>
                    post(`/api/switching/${id}/actions`, {
                      command_id: command,
                      version: row.version,
                      action,
                      comment: f.get('comment'),
                      ...(action === 'confirm_step'
                        ? {
                            conditions_confirmed: f.get('conditions_confirmed') === 'on',
                            observed_state: f.get('observed_state'),
                          }
                        : {}),
                    }),
                  () => setAction(''),
                );
              }}
            >
              {action === 'confirm_step' && (
                <>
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
                {action === 'confirm_step'
                  ? 'Наблюдение оператора и проверенные условия'
                  : action === 'cancel'
                    ? 'Разбор выполненных действий'
                    : 'Основание'}

                <textarea name="comment" required={action !== 'start'} />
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
