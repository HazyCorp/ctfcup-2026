import { useApi } from '../../api';
import { ErrorMessage } from '../../ui';
import { useRows, useSave } from '../shared/queries';
import { Loading } from '../shared/Loading';
import { Table } from '../shared/Table';
import { District } from '../shared/fields';

export function Sources() {
  const { post } = useApi();
  const q = useRows('telemetry/sources'),
    districts = useRows('districts'),
    save = useSave();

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
