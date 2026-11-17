import { useState } from 'react';
import { date, Empty } from '../../ui';
import { type Access, type Directory, type Row } from '../shared/types';
import { useData } from '../shared/queries';
import { QueryState } from '../shared/presentation';
import { planner } from '../shared/permissions';
import { goPlan, quantity } from '../shared/format';
import { PlanForm } from '../plans/PlanForm';

export function Templates({ directory, can, userId }: Access & { directory: Directory }) {
  const query = useData('/templates');

  const [selected, setSelected] = useState<Row | null>(null);

  return (
    <>
      <div className="restore-subheading">
        <div>
          <h2>Шаблоны восстановления</h2>
          <p className="muted">Сохранённые последовательности работ для повторяющихся аварий.</p>
        </div>
      </div>

      <QueryState query={query}>
        {query.data?.items.length ? (
          <div className="restore-template-list">
            {query.data.items.map((t: Row) => (
              <article key={t.id}>
                <div>
                  <h3>{t.name}</h3>
                  <p>{t.description || 'Описание не указано'}</p>
                  <small>
                    {directory.districts.find((d) => d.id === t.district_id)?.name} · Работ:{' '}
                    {t.tasks.length} · {date(t.created_at)}
                  </small>
                </div>

                {planner(can) && (
                  <button className="primary" onClick={() => setSelected(t)}>
                    Создать по шаблону
                  </button>
                )}

                <details>
                  <summary>Состав работ</summary>
                  <ol className="restore-template-tasks">
                    {t.tasks.map((task: Row) => (
                      <li key={task.key}>
                        <strong>{task.title}</strong>
                        <span>
                          {task.duration_minutes} мин · Через {quantity(task.offset_minutes)} мин от
                          начала
                        </span>

                        <p>{task.instructions}</p>
                        {task.safety_checklist.length > 0 && (
                          <small>Допуск: {task.safety_checklist.join('; ')}</small>
                        )}
                      </li>
                    ))}
                  </ol>
                </details>
              </article>
            ))}
          </div>
        ) : (
          <Empty>
            Откройте готовый план и выберите «Сохранить как шаблон». Следующий план получит те же
            работы и зависимости.
          </Empty>
        )}
      </QueryState>

      {selected && (
        <PlanForm
          directory={directory}
          template={selected}
          userId={userId}
          close={() => setSelected(null)}
          saved={(p) => {
            setSelected(null);
            goPlan(p.id);
          }}
        />
      )}
    </>
  );
}
