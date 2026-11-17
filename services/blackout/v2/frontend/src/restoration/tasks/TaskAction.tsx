import { useState } from 'react';
import { Modal } from '../../ui';
import { type Directory, type Row } from '../shared/types';
import { Form } from '../shared/Form';
import { NumberField } from '../shared/fields';
import { useOperation } from '../shared/useOperation';
import { units, actionNames } from '../shared/labels';

export function TaskAction({
  plan,
  task,
  action,
  directory,
  close,
}: {
  plan: Row;
  task: Row;
  action: string;
  directory: Directory;
  close: () => void;
}) {
  const operation = useOperation();

  const [version] = useState(task.version);
  const [checked, setChecked] = useState<string[]>([]);
  const [consumption, setConsumption] = useState<Row[]>(
    task.requirements.map((r: Row) => ({ requirement_id: r.id, quantity: Number(r.reserved) })),
  );

  const title = action === 'start' ? actionNames.task_start : actionNames[action];

  return (
    <Modal title={title} close={close}>
      <Form
        operation={operation}
        button={title}
        submit={async (v) => {
          const body: Row = { action, version, comment: v.comment };

          if (action === 'start')
            body.safety_confirmed = task.safety_checklist.filter((s: string) =>
              checked.includes(s),
            );

          if (action === 'progress') body.progress = Number(v.progress);
          if (action === 'report') body.consumption = consumption;
          if (await operation.run('/plans/' + plan.id + '/tasks/' + task.id + '/actions', body))
            close();
        }}
      >
        <p>
          <strong>{task.title}</strong>
        </p>

        {action === 'start' && (
          <fieldset>
            <legend>Допуск к работе</legend>
            {task.safety_checklist.map((s: string) => (
              <label className="checkbox" key={s}>
                <input
                  type="checkbox"
                  required
                  checked={checked.includes(s)}
                  onChange={(e) =>
                    setChecked(e.target.checked ? [...checked, s] : checked.filter((c) => c !== s))
                  }
                />

                {s}
              </label>
            ))}

            {task.safety_checklist.length === 0 && (
              <p className="muted">Дополнительные проверки в плане не указаны.</p>
            )}
          </fieldset>
        )}

        {action === 'progress' && (
          <NumberField
            label="Готовность, %"
            name="progress"
            value={task.progress}
            min={task.progress}
            max={99}
          />
        )}

        {action === 'report' && (
          <fieldset>
            <legend>Фактический расход</legend>
            {task.requirements.map((r: Row, i: number) => {
              const material = directory.materials.find((m) => m.id === r.material_id);

              return (
                <label key={r.id}>
                  {material?.name || 'Материал'} ({units[material?.unit]})
                  <input
                    type="number"
                    min={0}
                    max={r.reserved}
                    step={0.001}
                    required
                    value={consumption[i]?.quantity ?? 0}
                    onChange={(e) =>
                      setConsumption(
                        consumption.map((c, index) =>
                          index === i ? { ...c, quantity: Number(e.target.value) } : c,
                        ),
                      )
                    }
                  />
                  <small>
                    В резерве: {r.reserved}. Неиспользованное количество освободится после приёмки.
                  </small>
                </label>
              );
            })}

            {task.requirements.length === 0 && <p className="muted">Материалы не предусмотрены.</p>}
          </fieldset>
        )}

        {action === 'accept' && (
          <div className="restore-report-preview">
            <h3>Отчёт бригады</h3>
            <p>{task.completion_report}</p>
            <ul>
              {task.material_usage.map((u: Row) => {
                const requirement = task.requirements.find((r: Row) => r.id === u.requirement_id);
                const material = directory.materials.find((m) => m.id === requirement?.material_id);

                return (
                  <li key={u.requirement_id}>
                    {material?.name}: {u.quantity} {units[material?.unit]}
                  </li>
                );
              })}
            </ul>
          </div>
        )}

        {action !== 'start' && (
          <label>
            {action === 'report'
              ? 'Результат работы и испытаний'
              : action === 'block'
                ? 'Причина остановки'
                : 'Комментарий к работе'}

            <textarea
              name="comment"
              required={action !== 'accept'}
              maxLength={action === 'report' ? 10000 : 4000}
            />
          </label>
        )}
      </Form>
    </Modal>
  );
}
