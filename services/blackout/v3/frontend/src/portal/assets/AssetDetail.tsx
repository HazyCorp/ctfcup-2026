import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useApi } from '../../api';
import { Modal } from '../../ui';
import { useRow } from '../shared/queries';
import { Loading } from '../shared/Loading';
import { assetTypes } from '../shared/labels';
import { MeasurementChart } from './MeasurementChart';
import { Attachments } from '../attachments/Attachments';
import { type Row } from '../shared/types';

export function AssetDetail({
  id,
  close,
  edit,
}: {
  id: string;
  close: () => void;
  edit?: (r: Row) => void;
}) {
  const { api, organizationId } = useApi();
  const q = useRow('assets', id);

  const [period, setPeriod] = useState('1h'),
    [anchor, setAnchor] = useState(Date.now());

  const spans: Record<string, number> = {
    '15m': 900000,
    '1h': 3600000,
    '24h': 86400000,
    '7d': 604800000,
  };
  const from = new Date(anchor - spans[period]).toISOString(),
    to = new Date(anchor).toISOString(),
    resolution = period === '15m' ? 'raw' : period === '1h' ? 'minute' : 'hour';

  const history = useQuery({
    queryKey: [organizationId, 'measurements', id, period, anchor],
    queryFn: () =>
      api(
        `/api/assets/${id}/measurements?from=${encodeURIComponent(from)}&to=${encodeURIComponent(to)}&resolution=${resolution}`,
      ),
  });

  const row = q.data;

  return (
    <Modal title={row?.designation || 'Карточка оборудования'} close={close}>
      <Loading q={q} />
      {row && (
        <>
          <dl className="detail-data">
            <div>
              <dt>Тип</dt>
              <dd>{assetTypes[row.type]}</dd>
            </div>
            <div>
              <dt>Версия</dt>
              <dd>{row.version}</dd>
            </div>
            <div>
              <dt>Параметры</dt>
              <dd>
                {Object.entries(row.parameters || {}).map(([k, v]) => (
                  <div key={k}>
                    {k === 'voltage_kv' ? 'Напряжение, кВ' : k}: {typeof v === 'object' ? JSON.stringify(v) : String(v)}
                  </div>
                ))}
              </dd>
            </div>

            <div>
              <dt>Ограничения</dt>
              <dd>{row.restrictions || 'Нет'}</dd>
            </div>
          </dl>

          {edit && <button onClick={() => edit(row)}>Редактировать</button>}
          <h3 style={{ marginTop: 24 }}>Измерения</h3>
          <div className="toolbar">
            <select
              aria-label="Интервал измерений"
              value={period}
              onChange={(e) => {
                setPeriod(e.target.value);
                setAnchor(Date.now());
              }}
            >
              <option value="15m">15 минут</option>
              <option value="1h">1 час</option>
              <option value="24h">24 часа</option>
              <option value="7d">7 дней</option>
            </select>

            <button onClick={() => setAnchor(Date.now())}>Обновить график</button>
          </div>

          <Loading q={history} />
          {history.isSuccess && history.data?.truncated && (
            <p className="notice">Показана часть измерений. Выберите меньший интервал.</p>
          )}

          {history.isSuccess && history.data && (
            <MeasurementChart rows={history.data.items}
              from={history.data.bucket_from || history.data.from}
              to={history.data.bucket_to || history.data.to} />
          )}
          <Attachments owner="asset" id={id} />
        </>
      )}
    </Modal>
  );
}
