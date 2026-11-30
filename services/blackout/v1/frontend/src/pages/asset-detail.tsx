import { Loading } from '../components/page';
import { assetTypes } from '../constants';
import { useRow } from '../hooks/queries';
import { type Row } from '../types';
import { Modal } from '../ui';

export function AssetDetail({
  id,
  close,
  edit,
}: {
  id: string;
  close: () => void;
  edit?: (r: Row) => void;
}) {
  const q = useRow('assets', id);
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
        </>
      )}
    </Modal>
  );
}
