import { useCallback, useState, type FormEvent } from 'react';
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
  const { api, post } = useApi();
  const q = useRows('members'),
    districts = useRows('districts');

  const [editing, setEditing] = useState<Row | null>(),
    [newDistrict, setNewDistrict] = useState(false),
    [resetCode, setResetCode] = useState('');

  const save = useSave(),
    close = useCallback(() => {
      setEditing(undefined);
      setResetCode('');
    }, []);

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
    <>
      {heading(
        'Сотрудники и районы',
        can('org_admin') && (
          <button className="primary" onClick={() => setEditing(null)}>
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
        onSelect={can('org_admin') ? setEditing : undefined}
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

      {editing !== undefined && (
        <Modal title={editing ? 'Доступ сотрудника' : 'Добавить сотрудника'} close={close}>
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

              {districts.data?.items.map((d) => (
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
                    const r = await post(`/api/members/${editing.id}/reset`, {});

                    setResetCode(r.code);
                  })
                }
              >
                Выдать код восстановления пароля
              </button>

              {resetCode && (
                <p className="notice">
                  Одноразовый код (15 минут):{' '}
                  <code style={{ overflowWrap: 'anywhere' }}>{resetCode}</code>
                </p>
              )}
            </section>
          )}
        </Modal>
      )}
    </>
  );
}
