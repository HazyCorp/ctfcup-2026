import { useEffect, useState, type FormEvent } from 'react';
import { useApi } from '../../api';
import { ErrorMessage, Modal } from '../../ui';
import { useRows, useSave } from '../shared/queries';
import { type Row } from '../shared/types';
import { roles } from '../shared/labels';
import { heading } from '../shared/heading';
import { Loading } from '../shared/Loading';
import { Table } from '../shared/Table';

export function Members({
  can,
  userId,
  allDistricts,
}: {
  can: (r: string) => boolean;
  userId: string;
  allDistricts: boolean;
}) {
  const { post } = useApi();
  const q = useRows('members');
  const districts = useRows('districts');
  const [selection, setSelection] = useState<{ id: string | null }>();
  const [newDistrict, setNewDistrict] = useState(false);
  const save = useSave();
  const editing = selection?.id ? q.data?.items.find((row) => row.id === selection.id) : null;
  const canEdit = can('org_admin');

  useEffect(() => {
    if (selection && (!canEdit || (selection.id !== null && !editing))) {
      setSelection((current) => (current === selection ? undefined : current));
    }
  }, [selection, canEdit, editing]);

  function close() {
    setSelection((current) => (current === selection ? undefined : current));
  }

  return (
    <>
      {heading(
        'Сотрудники и районы',
        canEdit && (
          <button className="primary" onClick={() => setSelection({ id: null })}>
            Добавить сотрудника
          </button>
        ),
      )}

      <Loading q={q} />
      <Table
        rows={q.data?.items || []}
        columns={[
          [
            'display_name',
            'Сотрудник',
            (r) => (
              <>
                {r.display_name}
                {r.id === userId ? ' (вы)' : ''}
              </>
            ),
          ],
          ['email', 'Почта'],
          ['roles', 'Роли', (r) => r.roles.map((k: string) => roles[k]).join(', ')],
          [
            'all_districts',
            'Область',
            (r) =>
              r.all_districts
                ? 'Все районы'
                : r.district_ids
                    .map((id: string) => districts.data?.items.find((d) => d.id === id)?.name)
                    .join(', '),
          ],
          ['enabled', 'Доступ', (r) => (r.enabled ? 'Активен' : 'Отключён')],
        ]}
        onSelect={canEdit ? (row) => setSelection({ id: row.id }) : undefined}
      />

      <div className="section-heading">
        <h2>Районы обслуживания</h2>
        {can('org_admin') && <button onClick={() => setNewDistrict(true)}>Добавить район</button>}
      </div>

      <Table rows={districts.data?.items || []} columns={[['name', 'Район']]} />
      {newDistrict && (
        <Modal title="Новый район" close={() => setNewDistrict(false)}>
          <form
            onSubmit={(e) => {
              e.preventDefault();

              const f = new FormData(e.currentTarget);

              save.run(
                () => post('/api/districts', { name: f.get('name') }),
                () => setNewDistrict(false),
              );
            }}
          >
            <label>
              Название
              <input name="name" required />
            </label>

            <ErrorMessage error={save.error} />
            <button className="primary" disabled={save.pending}>
              Добавить район
            </button>
          </form>
        </Modal>
      )}

      {selection && canEdit && (selection.id === null || editing) && (
        <MemberEditor
          key={JSON.stringify(editing)}
          editing={editing ?? null}
          districts={districts.data?.items ?? []}
          allDistricts={allDistricts}
          close={close}
        />
      )}
    </>
  );
}

function MemberEditor({
  editing,
  districts,
  allDistricts,
  close,
}: {
  editing: Row | null;
  districts: Row[];
  allDistricts: boolean;
  close: () => void;
}) {
  const { api, post } = useApi();
  const [resetCode, setResetCode] = useState('');
  const save = useSave();

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();

    const f = new FormData(e.currentTarget);

    await save.run(
      () =>
        api(`/api/members${editing ? '/' + editing.id : ''}`, {
          method: editing ? 'PUT' : 'POST',
          body: JSON.stringify({
            email: f.get('email'),
            roles: f.getAll('roles'),
            district_ids: f.getAll('district_ids'),
            all_districts: f.get('all_districts') === 'on',
            enabled: f.get('enabled') === 'on',
          }),
        }),
      close,
    );
  }

  return (
    <Modal title={editing ? 'Доступ сотрудника' : 'Добавить сотрудника'} close={close}>
      {editing && <p>{editing.display_name} · {editing.email}</p>}
      <form onSubmit={submit}>
        {!editing && (
          <>
            <p className="muted">
              Сотрудник должен сначала зарегистрировать свою учётную запись.
            </p>

            <label>
              Электронная почта
              <input type="email" name="email" required />
            </label>
          </>
        )}

        <fieldset>
          <legend>Роли</legend>
          {Object.entries(roles).map(([key, text]) => (
            <label className="checkbox" key={key}>
              <input
                type="checkbox"
                name="roles"
                value={key}
                defaultChecked={editing?.roles?.includes(key)}
              />

              {text}
            </label>
          ))}
        </fieldset>

        <fieldset>
          <legend>Районы доступа</legend>
          <label className="checkbox">
            <input
              type="checkbox"
              name="all_districts"
              defaultChecked={editing?.all_districts ?? true}
            />
            Все районы
          </label>

          {districts.map((d) => (
            <label className="checkbox" key={d.id}>
              <input
                type="checkbox"
                name="district_ids"
                value={d.id}
                defaultChecked={editing?.district_ids?.includes(d.id)}
              />

              {d.name}
            </label>
          ))}
        </fieldset>

        <label className="checkbox">
          <input type="checkbox" name="enabled" defaultChecked={editing?.enabled ?? true} />
          Доступ активен
        </label>

        <ErrorMessage error={save.error} />
        <button className="primary" disabled={save.pending}>
          Сохранить права
        </button>
      </form>

      {editing && allDistricts && (
        <section style={{ marginTop: 24 }}>
          <button
            disabled={save.pending}
            onClick={() =>
              save.run(async () => {
                setResetCode('');
                const r = await post(`/api/members/${editing.id}/reset`, {});

                setResetCode(r.code);
              })
            }
          >
            Выдать код восстановления пароля
          </button>

          {resetCode && (
            <p className="notice">
              Код для {editing.display_name} ({editing.email}), 15 минут{' — '}
              <code style={{ overflowWrap: 'anywhere' }}>{resetCode}</code>
            </p>
          )}
        </section>
      )}
    </Modal>
  );
}
