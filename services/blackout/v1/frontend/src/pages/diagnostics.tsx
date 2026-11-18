import { useQuery } from '@tanstack/react-query';
import { useApi } from '../api';
import { heading, Loading } from '../components/page';
import { Table } from '../components/table';
import { useRows, useSave } from '../hooks/queries';
import { Badge, date, ErrorMessage } from '../ui';

export function Diagnostics() {
  const { api, organizationId, post } = useApi();
  const status = useQuery({
    queryKey: [organizationId, 'diagnostics'],
    queryFn: () => api('/api/diagnostics'),
    refetchInterval: 15000,
  });
  const failed = useRows('failed-messages');
  const save = useSave();

  return (
    <>
      {heading('Диагностика')}
      <ErrorMessage error={status.error || save.error} />
      {status.data && (
        <section className="panel">
          <h2>Состояние сервисов</h2>
          <dl className="detail-data">
            {Object.entries(status.data.dependencies || {}).map(([k, v]) => (
              <div key={k}>
                <dt>
                  {{
                    postgres: 'Документы и пользователи',
                    telemetry_history: 'История измерений',
                    garage: 'Вложения',
                    nats: 'Доставка событий',
                    temporal_worker: 'Обработка процессов',
                    bootstrap: 'Инициализация',
                  }[k] || k}
                </dt>
                <dd>
                  <Badge value={v} />
                </dd>
              </div>
            ))}
          </dl>
        </section>
      )}
      <div className="section-heading">
        <h2>События с ошибками обработки</h2>
      </div>
      <Loading q={failed} />
      <Table
        rows={failed.data?.items || []}
        columns={[
          ['created_at', 'Получено', (r) => date(r.created_at)],
          ['error_code', 'Причина'],
          ['deliveries', 'Попыток'],
          [
            'replayed_at',
            'Повторная обработка',
            (r) =>
              r.replayed_at ? (
                date(r.replayed_at)
              ) : r.replay_pending ? (
                'В очереди'
              ) : (
                <button
                  disabled={save.pending}
                  onClick={() => save.run(() => post(`/api/failed-messages/${r.id}/replay`, {}))}
                >
                  Повторить обработку
                </button>
              ),
          ],
        ]}
      />
    </>
  );
}
