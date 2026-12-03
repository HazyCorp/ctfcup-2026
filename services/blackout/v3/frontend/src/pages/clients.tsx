import { useState } from 'react';
import { useApi } from '../api';
import { District } from '../components/forms';
import { heading, Loading } from '../components/page';
import { Table } from '../components/table';
import { useRows, useSave } from '../hooks/queries';
import { type Row } from '../types';
import { ErrorMessage, Modal } from '../ui';

export function Clients({ can }: { can: (r: string) => boolean }) {
  const { api, post } = useApi();
  const q = useRows('oidc/clients');
  const save = useSave();
  const [creating, setCreating] = useState(false);
  const [kind, setKind] = useState('public');
  const [created, setCreated] = useState<Row>();

  return (
    <>
      {heading(
        'Клиенты интеграций',
        can('org_admin') && (
          <button className="primary" onClick={() => setCreating(true)}>
            Создать клиента
          </button>
        ),
      )}
      <Loading q={q} />
      <ErrorMessage error={save.error} />
      {created && (
        <section className="panel" style={{ marginBottom: 24 }}>
          <h2>Клиент создан</h2>
          <p>
            Идентификатор: <code>{created.client_id}</code>
          </p>
          {created.client_secret && (
            <>
              <p className="notice">
                Секрет показывается один раз. Сохраните его в защищённом хранилище вашей интеграции.
              </p>
              <code style={{ overflowWrap: 'anywhere' }}>{created.client_secret}</code>
            </>
          )}
          <div style={{ marginTop: 16 }}>
            <button onClick={() => setCreated(undefined)}>Готово</button>
          </div>
        </section>
      )}
      <Table
        rows={q.data?.items || []}
        columns={[
          ['name', 'Название'],
          ['client_id', 'Идентификатор'],
          ['type', 'Тип', (r) => (r.type === 'machine' ? 'Сервисный' : 'Публичный PKCE')],
          ['scopes', 'Области доступа', (r) => r.scopes?.join(', ')],
          [
            'actions',
            'Действия',
            (r) =>
              can('org_admin') && (
                <button
                  onClick={() => {
                    if (window.confirm(`Отозвать клиента «${r.name}» и его авторизации?`))
                      save.run(() => api(`/api/oidc/clients/${r.id}`, { method: 'DELETE' }));
                  }}
                >
                  Отозвать
                </button>
              ),
          ],
        ]}
      />
      {creating && (
        <Modal title="Новый клиент интеграции" close={() => setCreating(false)}>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const f = new FormData(e.currentTarget);

              save.run(
                async () => {
                  const result = await post('/api/oidc/clients', {
                    name: f.get('name'),
                    type: kind,
                    redirect_uris: String(f.get('redirect_uris') || '')
                      .split(/\n/)
                      .map((s) => s.trim())
                      .filter(Boolean),
                    scopes: String(f.get('scopes') || '')
                      .split(/[\s,]+/)
                      .filter(Boolean),
                  });

                  setCreated(result);
                },
                () => setCreating(false),
              );
            }}
          >
            <label>
              Название
              <input name="name" required />
            </label>
            <label>
              Тип клиента
              <select value={kind} onChange={(e) => setKind(e.target.value)}>
                <option value="public">Публичный (Authorization Code + PKCE)</option>
                <option value="machine">Сервисный (Client Credentials)</option>
              </select>
            </label>
            {kind === 'public' && (
              <label>
                Адреса возврата (по одному в строке)
                <textarea
                  name="redirect_uris"
                  placeholder="http://localhost:8090/callback"
                  required
                />
              </label>
            )}
            <label>
              Области доступа
              <input
                name="scopes"
                defaultValue={kind === 'public' ? 'openid profile' : 'assets:read'}
                key={kind}
                required
              />
            </label>
            <p className="muted">
              Клиент получает доступ только в пределах текущей организации и указанных областей.
            </p>
            <ErrorMessage error={save.error} />
            <button className="primary" disabled={save.pending}>
              Создать клиента
            </button>
          </form>
        </Modal>
      )}
    </>
  );
}

export function Sources() {
  const { post } = useApi();
  const q = useRows('telemetry/sources');
  const districts = useRows('districts');
  const save = useSave();

  return (
    <section style={{ marginTop: 32 }}>
      <h2>Источники телеметрии</h2>
      <Loading q={q} />
      <Table
        rows={(q.data?.items || []).map((r) => ({ ...r, id: r.source_id + '-' + r.district_id }))}
        columns={[
          ['source_id', 'Источник'],
          [
            'district_id',
            'Район',
            (r) => districts.data?.items.find((d) => d.id === r.district_id)?.name || '—',
          ],
          ['enabled', 'Приём', (r) => (r.enabled ? 'Разрешён' : 'Отключён')],
        ]}
      />
      <form
        className="panel narrow"
        style={{ marginTop: 16 }}
        onSubmit={(e) => {
          e.preventDefault();
          const form = e.currentTarget;

          save.run(
            () => post('/api/telemetry/sources', Object.fromEntries(new FormData(form))),
            () => form.reset(),
          );
        }}
      >
        <h3>Зарегистрировать источник</h3>
        <District districts={districts.data?.items || []} />
        <label>
          Идентификатор источника
          <input name="source_id" pattern="[A-Za-z0-9_-]{1,64}" required />
          <small className="muted">Латинские буквы, цифры, дефис или подчёркивание.</small>
        </label>
        <ErrorMessage error={save.error} />
        <button disabled={save.pending}>Разрешить приём измерений</button>
      </form>
    </section>
  );
}
