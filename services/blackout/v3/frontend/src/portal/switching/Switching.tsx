import { useCallback, useState, type FormEvent } from 'react';
import { useApi } from '../../api';
import { Badge, ErrorMessage, Modal } from '../../ui';
import { useArchivePage, useRows, useSave } from '../shared/queries';
import { type Row } from '../shared/types';
import { heading } from '../shared/heading';
import { ArchivePages, Loading } from '../shared/Loading';
import { Table } from '../shared/Table';
import { SwitchingDetail } from './SwitchingDetail';
import { District } from '../shared/fields';

export function Switching({ can, userId }: { can: (r: string) => boolean; userId: string }) {
  const { api } = useApi();
  const q = useArchivePage('switching'),
    assets = useRows('assets'),
    districts = useRows('districts');

  const [editing, setEditing] = useState<Row | null>(),
    [selected, setSelected] = useState<string>(),
    [steps, setSteps] = useState<Row[]>([]);

  const save = useSave(),
    close = useCallback(() => setEditing(undefined), []);

  const operational = can('dispatcher') || can('senior_dispatcher');

  function edit(row: Row | null) {
    setEditing(row);
    setSteps(row?.steps || [{ asset_id: '', action: 'open', condition: '' }]);
  }

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();

    const f = new FormData(e.currentTarget);

    await save.run(
      () =>
        api(`/api/switching${editing ? '/' + editing.id : ''}`, {
          method: editing ? 'PUT' : 'POST',
          body: JSON.stringify({
            district_id: f.get('district_id'),
            title: f.get('title'),
            steps,
            ...(editing ? { version: editing.version } : {}),
          }),
        }),
      close,
    );
  }

  return (
    <>
      {heading(
        'Программы переключений',
        operational && (
          <button className="primary" onClick={() => edit(null)}>
            Подготовить программу
          </button>
        ),
      )}

      <Loading q={q} />
      <Table
        rows={q.data?.items || []}
        columns={[
          ['title', 'Программа'],
          ['status', 'Состояние', (r) => <Badge value={r.status} />],
          ['version', 'Версия'],
          [
            'current_step',
            'Выполнено шагов',
            (r) => `${r.current_step || 0} / ${r.steps?.length || 0}`,
          ],
          ['approved_version', 'Согласована версия'],
        ]}
        onSelect={(r) => setSelected(r.id)}
      />
      <ArchivePages query={q} label="Страницы программ" />

      {selected && (
        <SwitchingDetail
          id={selected}
          userId={userId}
          can={can}
          close={() => setSelected(undefined)}
          edit={(row) => {
            setSelected(undefined);
            edit(row);
          }}
        />
      )}

      {editing !== undefined && (
        <Modal title={editing ? 'Изменить программу' : 'Новая программа'} close={close}>
          <form onSubmit={submit}>
            <label>
              Название
              <input name="title" defaultValue={editing?.title} required />
            </label>

            <District districts={districts.data?.items || []} initial={editing?.district_id} />
            <h3>Последовательность действий</h3>
            {steps.map((step, i) => (
              <fieldset key={i}>
                <legend>Шаг {i + 1}</legend>
                <div className="form-grid">
                  <label>
                    Оборудование
                    <select
                      required
                      value={step.asset_id}
                      onChange={(e) =>
                        setSteps((s) =>
                          s.map((x, k) => (k === i ? { ...x, asset_id: e.target.value } : x)),
                        )
                      }
                    >
                      <option value="">Выберите объект</option>
                      {assets.data?.items.map((a) => (
                        <option key={a.id} value={a.id}>
                          {a.designation}
                        </option>
                      ))}
                    </select>
                  </label>

                  <label>
                    Действие
                    <select
                      value={step.action}
                      onChange={(e) =>
                        setSteps((s) =>
                          s.map((x, k) => (k === i ? { ...x, action: e.target.value } : x)),
                        )
                      }
                    >
                      <option value="open">Отключить</option>
                      <option value="close">Включить</option>
                    </select>
                  </label>
                </div>

                <label>
                  Условие выполнения
                  <input
                    required
                    value={step.condition}
                    onChange={(e) =>
                      setSteps((s) =>
                        s.map((x, k) => (k === i ? { ...x, condition: e.target.value } : x)),
                      )
                    }
                  />
                </label>

                {steps.length > 1 && (
                  <button
                    type="button"
                    className="text-button"
                    onClick={() => setSteps((s) => s.filter((_, k) => k !== i))}
                  >
                    Удалить шаг
                  </button>
                )}
              </fieldset>
            ))}

            <button
              type="button"
              onClick={() =>
                setSteps((s) => [...s, { asset_id: '', action: 'open', condition: '' }])
              }
            >
              Добавить шаг
            </button>

            <ErrorMessage error={save.error} />
            <button className="primary" disabled={save.pending}>
              Сохранить программу
            </button>
          </form>
        </Modal>
      )}
    </>
  );
}
