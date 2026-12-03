import { useCurrentTelemetry } from '../hooks/current-telemetry';
import { Network } from '../components/network';
import { heading } from '../components/page';
import { Table } from '../components/table';
import { useRows } from '../hooks/queries';
import { Badge, date, ErrorMessage } from '../ui';

export function Overview({ navigate }: { navigate: (p: string) => void }) {
  const assets = useRows('assets');
  const telemetry = useCurrentTelemetry(true);
  const topology = useRows('topology?status=published');
  const page = telemetry.available ? telemetry.page : undefined;
  const missing = telemetry.loading ? '…' : '—';

  return (
    <>
      {heading('Обзор сети')}
      <ErrorMessage error={assets.error || topology.error || telemetry.error} />
      <div className="stats">
        {[
          ['Объектов оборудования', page?.counts?.assets ?? missing],
          ['Открытых аварий', page?.counts?.incidents ?? missing],
          ['Нарядов в работе', page?.counts?.workorders ?? missing],
          ['Устаревших измерений', telemetry.staleCount ?? missing],
        ].map(([label, value]) => (
          <div className="stat" key={label}>
            <strong>{value}</strong>
            <span>{label}</span>
          </div>
        ))}
      </div>
      {page?.truncated && (
        <p className="muted">На схеме показаны первые {page.items.length} измерений сети.
          {' '}Счётчики рассчитаны по всем доступным записям на {date(page.as_of)}.</p>
      )}
      <div className="section-heading">
        <h2>Физическая схема</h2>
        <button onClick={() => navigate('topology')}>Открыть схему</button>
      </div>
      <Network
        assets={assets.data?.items || []}
        graph={topology.data?.items[0]}
        telemetry={telemetry}
      />
      <div className="section-heading">
        <h2>Требуют внимания</h2>
        <button onClick={() => navigate('incidents')}>Все аварии</button>
      </div>
      {page && <Table
        rows={page.attention || []}
        columns={[
          ['title', 'Авария'],
          ['priority', 'Приоритет', (r) => <Badge value={r.priority} />],
          ['status', 'Состояние', (r) => <Badge value={r.status} />],
          ['created_at', 'Зарегистрирована', (r) => date(r.created_at)],
        ]}
        onSelect={() => navigate('incidents')}
      />}
      {page?.counts && page.counts.incidents > (page.attention?.length || 0) && (
        <p>Показаны последние {page.attention?.length} открытых аварий из {page.counts.incidents}.</p>
      )}
    </>
  );
}
