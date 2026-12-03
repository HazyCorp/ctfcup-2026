import { useCallback, useState, type FormEvent } from 'react';
import { useApi } from '../api';
import { AssetSelect, District, MemberSelect } from '../components/forms';
import { ArchivePages, heading, Loading, OlderRecords } from '../components/page';
import { Table } from '../components/table';
import { useArchivePage, useHistoryRows, useRows, useSave } from '../hooks/queries';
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
  const q = useArchivePage(crew ? 'workorders?assigned=me' : 'workorders');
  const districts = useRows('districts');
  const assets = useRows('assets');
  const members = useRows('members');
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
        rows={q.data?.items || []}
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
      <ArchivePages query={q} label="Страницы нарядов" />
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
              <RelatedIncident />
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

function RelatedIncident() {
  const incidents = useHistoryRows('incidents?view=options');
  return (
    <div>
      <label>
        Связанная авария
        <select name="incident_id">
          <option value="">Без аварии</option>
          {incidents.data?.items.map((incident) => (
            <option key={incident.id} value={incident.id}>{incident.title}</option>
          ))}
        </select>
      </label>
      <Loading q={incidents} />
      <OlderRecords query={incidents} />
    </div>
  );
}
