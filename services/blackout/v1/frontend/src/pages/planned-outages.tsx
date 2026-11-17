import { useState } from 'react';
import { useApi } from '../api';
import { AssetSelect, District } from '../components/forms';
import { heading, Loading } from '../components/page';
import { Table } from '../components/table';
import { useRows, useSave } from '../hooks/queries';
import { type Row } from '../types';
import { Badge, date, ErrorMessage, Modal } from '../ui';

export function PlannedOutages({ can }: { can: (r: string) => boolean }) {
  const { post } = useApi();
  const q = useRows('planned-outages');
  const districts = useRows('districts');
  const assets = useRows('assets');
  const [creating, setCreating] = useState(false);
  const [selected, setSelected] = useState<Row>();
  const [action, setAction] = useState('');
  const [command, setCommand] = useState(() => crypto.randomUUID());
  const save = useSave();
  const operational = can('dispatcher') || can('senior_dispatcher');

  return (
    <>
      {heading(
        'Плановые отключения',
        operational && (
          <button className="primary" onClick={() => setCreating(true)}>
            Запланировать отключение
          </button>
        ),
      )}
      <Loading q={q} />
      <Table
        rows={q.data?.items || []}
        columns={[
          ['title', 'Отключение'],
          ['status', 'Состояние', (r) => <Badge value={r.status} />],
          ['scheduled_start', 'Начало', (r) => date(r.scheduled_start)],
          ['scheduled_end', 'Окончание', (r) => date(r.scheduled_end)],
        ]}
        onSelect={setSelected}
      />
      {creating && (
        <Modal title="Плановое отключение" close={() => setCreating(false)}>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const f = new FormData(e.currentTarget);

              save.run(
                () =>
                  post('/api/planned-outages', {
                    title: f.get('title'),
                    district_id: f.get('district_id'),
                    asset_ids: f.getAll('asset_ids'),
                    scheduled_start: new Date(String(f.get('scheduled_start'))).toISOString(),
                    scheduled_end: new Date(String(f.get('scheduled_end'))).toISOString(),
                  }),
                () => setCreating(false),
              );
            }}
          >
            <label>
              Основание отключения
              <input name="title" required />
            </label>
            <District districts={districts.data?.items || []} />
            <AssetSelect assets={assets.data?.items || []} name="asset_ids" multiple />
            <div className="form-grid">
              <label>
                Начало
                <input type="datetime-local" name="scheduled_start" required />
              </label>
              <label>
                Окончание
                <input type="datetime-local" name="scheduled_end" required />
              </label>
            </div>
            <ErrorMessage error={save.error} />
            <button className="primary" disabled={save.pending}>
              Запланировать
            </button>
          </form>
        </Modal>
      )}
      {selected && (
        <Modal
          title={selected.title}
          close={() => {
            setSelected(undefined);
            setAction('');
          }}
        >
          <Badge value={selected.status} />
          <p style={{ marginTop: 16 }}>
            {date(selected.scheduled_start)} — {date(selected.scheduled_end)}
          </p>
          {operational && !selected.pending_command && (
            <div className="actions">
              {(selected.status === 'scheduled'
                ? [
                    ['activate', 'Начать отключение'],
                    ['cancel', 'Отменить'],
                  ]
                : selected.status === 'active'
                  ? [
                      ['complete', 'Подтвердить восстановление'],
                      ['cancel', 'Отменить'],
                    ]
                  : []
              ).map(([k, t]) => (
                <button
                  key={k}
                  onClick={() => {
                    setAction(k);
                    setCommand(crypto.randomUUID());
                  }}
                >
                  {t}
                </button>
              ))}
            </div>
          )}
          {action && (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const f = new FormData(e.currentTarget);

                save.run(
                  () =>
                    post(`/api/planned-outages/${selected.id}/actions`, {
                      command_id: command,
                      version: selected.version,
                      action,
                      comment: f.get('comment'),
                    }),
                  () => {
                    setSelected(undefined);
                    setAction('');
                  },
                );
              }}
            >
              <label>
                Подтверждение
                <textarea name="comment" required />
              </label>
              <ErrorMessage error={save.error} />
              <button disabled={save.pending}>Подтвердить действие</button>
            </form>
          )}
        </Modal>
      )}
    </>
  );
}
