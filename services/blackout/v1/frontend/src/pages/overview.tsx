import { heading } from '../components/page';
import { Table } from '../components/table';
import { useRows } from '../hooks/queries';
import { Badge, date, ErrorMessage } from '../ui';

export function Overview({ navigate }: { navigate: (p: string) => void }) {
  const assets = useRows('assets');
  const incidents = useRows('incidents');

  return (
    <>
      {heading('Обзор сети')}
      <ErrorMessage error={assets.error || incidents.error} />
      <div className="stats">
        {[
          ['Объектов оборудования', assets.data?.items.length ?? '—'],
          ['Открытых аварий', (incidents.data?.items || []).filter((i) => i.status !== 'resolved').length ?? '—'],
        ].map(([label, value]) => (
          <div className="stat" key={label}>
            <strong>{value}</strong>
            <span>{label}</span>
          </div>
        ))}
      </div>
      <div className="section-heading">
        <h2>Требуют внимания</h2>
        <button onClick={() => navigate('incidents')}>Все аварии</button>
      </div>
      <Table
        rows={(incidents.data?.items || []).filter((i) => i.status !== 'resolved')}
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
