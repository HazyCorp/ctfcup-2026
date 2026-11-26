import { date, Empty } from '../../ui';
import { Status, TaskProgress } from '../shared/presentation';
import type { Directory, Row } from '../shared/types';

export function TaskList({
  plan,
  directory,
  analysis,
  chooseTask,
}: {
  plan: Row;
  directory: Directory;
  analysis?: Row;
  chooseTask: (id: string) => void;
}) {
  return (
    <>
      {!plan.tasks.length ? (
        <Empty>
          Добавьте работы, назначьте бригады и укажите необходимые материалы. Затем проверьте
          готовность плана.
        </Empty>
      ) : (
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Работа</th>
                <th>Бригада</th>
                <th>Срок</th>
                <th>Состояние</th>
                <th>Готовность</th>
              </tr>
            </thead>

            <tbody>
              {plan.tasks.map((task: Row) => {
                const check = analysis?.tasks.find((t: Row) => t.id === task.id);

                return (
                  <tr key={task.id}>
                    <td>
                      <button className="text-button" onClick={() => chooseTask(task.id)}>
                        {task.sequence}. {task.title}
                      </button>

                      <small className="restore-cell-note">
                        {task.dependencies.length
                          ? `Предшественников: ${task.dependencies.length}`
                          : 'Без предшественников'}
                        {check?.blocked_by.length > 0
                          ? ` · Не принято: ${check.blocked_by.length}`
                          : ''}
                      </small>
                    </td>

                    <td>
                      {directory.crews.find((c) => c.id === task.crew_id)?.name || task.crew_id || (
                        <span className="restore-shortage">Не назначена</span>
                      )}
                    </td>
                    <td>
                      {date(task.planned_end)}
                      {check?.overdue && (
                        <small className="restore-cell-note restore-shortage">Срок прошёл</small>
                      )}
                    </td>
                    <td>
                      <Status value={task.status} />
                    </td>
                    <td>
                      <TaskProgress value={task.progress} />
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}
