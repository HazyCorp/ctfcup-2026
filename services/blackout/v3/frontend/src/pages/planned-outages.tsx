import { useState } from 'react';
import { useApi } from '../api';
import { AssetSelect, District } from '../components/forms';
import { heading, Loading, OlderRecords } from '../components/page';
import { Table } from '../components/table';
import { useDocumentAction } from '../hooks/document-action';
import { useHistoryRows, useRow, useRows, useSave } from '../hooks/queries';
import { Badge, date, ErrorMessage, Modal } from '../ui';

export function PlannedOutages({ can }: { can: (r: string) => boolean }) {
  const { post } = useApi();
  const q = useHistoryRows('planned-outages');
  const districts = useRows('districts');
  const assets = useRows('assets');
  const [creating, setCreating] = useState(false);
  const [selected, setSelected] = useState<string>();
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
        onSelect={(row) => setSelected(row.id)}
      />
      <OlderRecords query={q} />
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
        <PlannedOutageDetail
          id={selected}
          operational={operational}
          close={() => setSelected(undefined)}
        />
      )}
    </>
  );
}

function PlannedOutageDetail({
  id,
  operational,
  close,
}: {
  id: string;
  operational: boolean;
  close: () => void;
}) {
  const { post } = useApi();
  const q = useRow('planned-outages', id);
  const assets = useRows('assets');
  const row = q.data;
  const save = useSave();
  const { confirmation, stale, choose } = useDocumentAction(q.isError ? undefined : row);

  return (
    <Modal title={row?.title || 'Плановое отключение'} close={close}>
      <Loading q={q} />
      {row && (
        <>
          <div className="actions">
            <Badge value={row.status} />
            <span>Версия {row.version}</span>
          </div>
          <p>
            Оборудование:{' '}
            {(row.asset_ids || [])
              .map((id: string) => assets.data?.items.find((a) => a.id === id)?.designation || id)
              .join(', ')}
          </p>
          <p style={{ marginTop: 16 }}>
            {date(row.scheduled_start)} — {date(row.scheduled_end)}
          </p>
          {row.pending_command && <p role="status">Действие передано в обработку.</p>}
          {operational && !row.pending_command && (
            <div className="actions">
              {(row.status === 'scheduled'
                ? [
                    ['activate', 'Начать отключение'],
                    ['cancel', 'Отменить'],
                  ]
                : row.status === 'active'
                  ? [
                      ['complete', 'Подтвердить восстановление'],
                      ['cancel', 'Отменить'],
                    ]
                  : []
              ).map(([k, t]) => (
                <button key={k} disabled={save.pending} onClick={() => choose(k)}>
                  {t}
                </button>
              ))}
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
              onSubmit={(e) => {
                e.preventDefault();
                if (stale || save.pending) return;
                const f = new FormData(e.currentTarget);

                save.run(
                  () =>
                    post(`/api/planned-outages/${confirmation.document.id}/actions`, {
                      command_id: confirmation.command,
                      version: confirmation.document.version,
                      action: confirmation.action,
                      comment: f.get('comment'),
                    }),
                  close,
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
        </>
      )}
    </Modal>
  );
}
