import { type Row } from '../shared/types';
import { quantity } from '../shared/format';

export function CriticalPath({
  plan,
  analysis,
  selectTask,
}: {
  plan: Row;
  analysis: Row;
  selectTask: (id: string) => void;
}) {
  const start = new Date(plan.starts_at).getTime();
  const end = Math.max(
    new Date(plan.deadline).getTime(),
    new Date(analysis.estimated_finish || plan.deadline).getTime(),
  );
  const length = Math.max(60000, end - start);

  return (
    <section className="restore-section">
      <div className="restore-subheading">
        <h3>Зависимости и запас времени</h3>
        <span className="muted">От начала плана до срока восстановления</span>
      </div>

      <p className="muted">
        Полоса показывает расчётное время с учётом предшественников. Запас — на сколько можно
        сдвинуть работу, сохранив срок плана.
      </p>

      <div className="restore-schedule" role="list" aria-label="Расчётный график работ">
        {analysis.tasks.map((task: Row) => {
          const left = Math.max(
            0,
            ((new Date(task.earliest_start).getTime() - start) / length) * 100,
          );
          const width = Math.max(
            0.8,
            ((new Date(task.earliest_finish).getTime() - new Date(task.earliest_start).getTime()) /
              length) *
              100,
          );

          return (
            <div className="restore-schedule-row" key={task.id} role="listitem">
              <button className="text-button" onClick={() => selectTask(task.id)}>
                {task.sequence}. {task.title}
              </button>

              <div className="restore-track">
                <span
                  className={'restore-bar ' + (task.critical ? 'is-critical' : '')}
                  style={{ left: left + '%', width: Math.min(width, 100 - left) + '%' }}
                />
              </div>

              <span className={task.critical ? 'restore-shortage' : 'muted'}>
                {quantity(task.slack_minutes)} мин
              </span>
            </div>
          );
        })}
      </div>
    </section>
  );
}
