import { useCallback, useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { AssetSelect, District, MemberSelect } from '../components/forms';
import { heading, Loading } from '../components/page';
import { Table } from '../components/table';
import { useRows, useSave } from '../hooks/queries';
import { Badge, date, ErrorMessage, Modal } from '../ui';
import { WorkorderDetail } from './workorder-detail';

export function Workorders({
  can,
  userId,
  crew = false,
}: {
  can: (r: string) => boolean;
  userId: string;
  crew?: boolean;
}) {
  const { post } = useApi();
  const q = useRows('workorders');
  const districts = useRows('districts');
  const assets = useRows('assets');
  const members = useRows('members');
  const incidents = useRows('incidents');
  const [creating, setCreating] = useState(false);
  const [selected, setSelected] = useState<string>();
  const save = useSave();
  const close = useCallback(() => setCreating(false), []);

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const f = new FormData(e.currentTarget);
    const v = Object.fromEntries(f);

    await save.run(
      () =>
        post('/api/workorders', {
          ...v,
          asset_ids: f.getAll('asset_ids'),
          incident_id: v.incident_id || null,
          scheduled_start: v.scheduled_start
            ? new Date(String(v.scheduled_start)).toISOString()
            : undefined,
          scheduled_end: v.scheduled_end
            ? new Date(String(v.scheduled_end)).toISOString()
            : undefined,
        }),
      close,
    );
  }

  return (
    <>
      {heading(
        crew ? 'Кабинет бригады' : 'Ремонтные наряды',
        !crew && (can('dispatcher') || can('senior_dispatcher')) && (
          <button className="primary" onClick={() => setCreating(true)}>
            Назначить работы
          </button>
        ),
      )}
      <Loading q={q} />
      <Table
        rows={(q.data?.items || []).filter((r) => !crew || r.assignee_id === userId)}
        columns={[
          ['title', 'Наряд'],
          [
            'assignee_id',
            'Бригада',
            (r) => members.data?.items.find((m) => m.id === r.assignee_id)?.display_name || '—',
          ],
          ['status', 'Этап', (r) => <Badge value={r.status} />],
          ['scheduled_end', 'Срок', (r) => date(r.scheduled_end)],
          ['version', 'Версия'],
        ]}
        onSelect={(r) => setSelected(r.id)}
      />
      {selected && (
        <WorkorderDetail
          id={selected}
          userId={userId}
          can={can}
          close={() => setSelected(undefined)}
        />
      )}{' '}
      {creating && (
        <Modal title="Назначить ремонтные работы" close={close}>
          <form onSubmit={submit}>
            <label>
              Название наряда
              <input name="title" required />
            </label>
            <div className="form-grid">
              <District districts={districts.data?.items || []} />
              <MemberSelect members={members.data?.items || []} role="crew_lead" />
              <AssetSelect assets={assets.data?.items || []} multiple name="asset_ids" />
              <label>
                Связанная авария
                <select name="incident_id">
                  <option value="">Без аварии</option>
                  {incidents.data?.items.map((i) => (
                    <option key={i.id} value={i.id}>
                      {i.title}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                Начало работ
                <input name="scheduled_start" type="datetime-local" />
              </label>
              <label>
                Окончание работ
                <input name="scheduled_end" type="datetime-local" />
              </label>
            </div>
            <label>
              Описание работ
              <textarea name="description" />
            </label>
            <label>
              Ограничения
              <textarea name="restrictions" />
            </label>
            <ErrorMessage error={save.error} />
            <button className="primary" disabled={save.pending}>
              Назначить наряд
            </button>
          </form>
        </Modal>
      )}
    </>
  );
}
