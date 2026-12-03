import { date, Modal } from '../../ui';
import { type Access, type Directory, type Row } from '../shared/types';
import { useData } from '../shared/queries';
import { DirectoryChoices, QueryState, Status, TaskProgress } from '../shared/presentation';
import { planner } from '../shared/permissions';
import { quantity, requirementLabel } from '../shared/format';

export function TaskDetail({
  plan,
  task,
  analysis,
  directory,
  can,
  userId,
  close,
  edit,
  act,
  remove,
}: Access & {
  plan: Row;
  task: Row;
  analysis?: Row;
  directory: Directory;
  close: () => void;
  edit: () => void;
  act: (action: string) => void;
  remove: () => void;
}) {
  const labels = useData('/plans/' + plan.id + '/tasks/' + task.id + '?view=materials', task.requirements.length > 0);
  const cachedCrew = directory.crews.find((c) => c.id === task.crew_id);
  const crewDetail = useData('/crews/' + task.crew_id, !!task.crew_id && !cachedCrew);
  const crew = cachedCrew || crewDetail.data;
  const vehicle = directory.vehicles.find((v) => v.id === task.vehicle_id);
  const isLeader = crew?.leader_id === userId && can('crew_lead');
  const operate = isLeader || can('dispatcher') || can('senior_dispatcher');
  const accept =
    (can('dispatcher') || can('senior_dispatcher')) &&
    crew?.leader_id && crew.leader_id !== userId &&
    !task.previous_leader_ids?.includes(userId) &&
    task.reported_by !== userId;

  return (
    <Modal title={task.title} close={close}>
      <div className="restore-task-summary">
        <Status value={task.status} />
        <TaskProgress value={task.progress} />
      </div>

      <DirectoryChoices directory={directory} kinds={['assets', 'vehicles']} />
      <dl className="restore-facts">
        <div>
          <dt>Бригада</dt>
          <dd>{crew?.name || task.crew_id || 'Не назначена'}</dd>
        </div>
        <div>
          <dt>Техника</dt>
          <dd>{vehicle?.name || task.vehicle_id || 'Не требуется'}</dd>
        </div>
        <div>
          <dt>Плановое начало</dt>
          <dd>{date(task.planned_start)}</dd>
        </div>
        <div>
          <dt>Плановое окончание</dt>
          <dd>{date(task.planned_end)}</dd>
        </div>
        <div>
          <dt>Объект</dt>
          <dd>
            {directory.assets.find((a) => a.id === task.asset_id)?.designation || task.asset_id || 'Не указан'}
          </dd>
        </div>
        <div>
          <dt>Допуски</dt>
          <dd>{task.required_skills.join(', ') || 'Не указаны'}</dd>
        </div>
      </dl>

      {task.instructions && (
        <section className="restore-prose">
          <h3>Инструкции</h3>
          <p>{task.instructions}</p>
        </section>
      )}
      {task.block_reason && (
        <div className="notice">
          <strong>Причина остановки</strong>
          <p>{task.block_reason}</p>
        </div>
      )}

      {task.dependencies.length > 0 && (
        <section>
          <h3>Предшественники</h3>
          <ul className="restore-plain-list">
            {task.dependencies.map((id: string) => {
              const predecessor = plan.tasks.find((t: Row) => t.id === id);

              return (
                <li key={id}>
                  {predecessor?.title} <Status value={predecessor?.status} />
                </li>
              );
            })}
          </ul>
        </section>
      )}

      {task.safety_checklist.length > 0 && (
        <section>
          <h3>Допуск к работе</h3>
          <ul className="restore-plain-list">
            {task.safety_checklist.map((s: string) => (
              <li key={s}>
                <span className={task.safety_confirmed.includes(s) ? 'restore-available' : 'muted'}>
                  {task.safety_confirmed.includes(s) ? 'Подтверждено: ' : 'Проверить: '}
                </span>

                {s}
              </li>
            ))}
          </ul>
        </section>
      )}

      {task.requirements.length > 0 && (
        <section>
          <h3>Материалы работы</h3>
          <QueryState query={labels}>
          <div className="table-wrap">
            <table>
              <thead>
                <tr>
                  <th>Материал</th>
                  <th>План</th>
                  <th>Резерв</th>
                  <th>Расход</th>
                </tr>
              </thead>

              <tbody>
                {task.requirements.map((r: Row) => (
                  <tr key={r.id}>
                    <td>{requirementLabel({ ...r, ...labels.data?.labels[r.id] })}</td>
                    <td>{quantity(r.quantity)}</td>
                    <td>{quantity(r.reserved)}</td>
                    <td>{quantity(r.consumed)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          </QueryState>
        </section>
      )}

      {task.completion_report && (
        <section className="restore-report-preview">
          <h3>Результат работы</h3>
          <p>{task.completion_report}</p>
          <small>Передан {date(task.finished_at)}</small>
        </section>
      )}

      {analysis?.issues.length > 0 && (
        <div className="notice">
          <ul>
            {analysis?.issues.map((i: Row, index: number) => (
              <li key={index}>{i.message}</li>
            ))}
          </ul>
        </div>
      )}

      <div className="restore-action-bar">
        {plan.status === 'draft' && planner(can) && (
          <>
            <button className="primary" onClick={edit}>
              Изменить работу
            </button>
            <button onClick={remove}>Удалить работу</button>
          </>
        )}

        {plan.status === 'active' && operate && (
          <>
            {task.status === 'pending' && (
              <button className="primary" onClick={() => act('start')}>
                Начать работу
              </button>
            )}
            {task.status === 'running' && (
              <>
                <button className="primary" onClick={() => act('report')}>
                  Передать результат
                </button>
                <button onClick={() => act('progress')}>Обновить ход работ</button>
                <button onClick={() => act('block')}>Приостановить работу</button>
              </>
            )}

            {task.status === 'blocked' && (
              <button className="primary" onClick={() => act('resume')}>
                Возобновить работу
              </button>
            )}
          </>
        )}

        {plan.status === 'active' && accept && task.status === 'review' && (
          <>
            <button className="primary" onClick={() => act('accept')}>
              Принять работу
            </button>
            <button onClick={() => act('reject_report')}>Вернуть отчёт</button>
          </>
        )}
      </div>
    </Modal>
  );
}
