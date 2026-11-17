import { Network } from '../components/network';
import { heading } from '../components/page';
import { Table } from '../components/table';
import { useRows } from '../hooks/queries';
import { Badge, date, ErrorMessage } from '../ui';

export function Overview({ navigate }: { navigate: (p: string) => void }) {
  const assets = useRows('assets');
  const incidents = useRows('incidents');
  const orders = useRows('workorders');
  const telemetry = useRows('telemetry');
  const topology = useRows('topology');
  const ts = telemetry.data?.items || [];
  const as = assets.data?.items || [];
  const ins = incidents.data?.items || [];
  const ws = orders.data?.items || [];

  return (
    <>
      {heading('Обзор сети')}
      <ErrorMessage error={assets.error || incidents.error || orders.error} />
      <div className="stats">
        {[
          ['Объектов оборудования', assets.isPending ? '…' : as.length],
          [
            'Открытых аварий',
            incidents.isPending ? '…' : ins.filter((i) => i.status !== 'resolved').length,
          ],
          [
            'Нарядов в работе',
            orders.isPending
              ? '…'
              : ws.filter((w) => !['closed', 'cancelled'].includes(w.status)).length,
          ],
          ['Устаревших измерений', telemetry.isPending ? '…' : ts.filter((t) => t.stale).length],
        ].map(([label, value]) => (
          <div className="stat" key={label}>
            <strong>{value}</strong>
            <span>{label}</span>
          </div>
        ))}
      </div>
      <div className="section-heading">
        <h2>Физическая схема</h2>
        <button onClick={() => navigate('topology')}>Открыть схему</button>
      </div>
      <Network
        assets={as}
        graph={topology.data?.items?.find((t) => t.status === 'published')}
        telemetry={ts}
      />
      <div className="section-heading">
        <h2>Требуют внимания</h2>
        <button onClick={() => navigate('incidents')}>Все аварии</button>
      </div>
      <Table
        rows={ins.filter((i) => i.status !== 'resolved')}
        columns={[
          ['title', 'Авария'],
          ['priority', 'Приоритет', (r) => <Badge value={r.priority} />],
          ['status', 'Состояние', (r) => <Badge value={r.status} />],
          ['created_at', 'Зарегистрирована', (r) => date(r.created_at)],
        ]}
        onSelect={() => navigate('incidents')}
      />
    </>
  );
}
