import { date } from '../../ui';
import { Status, TaskProgress } from '../shared/presentation';
import { planner, planActionsFor } from '../shared/permissions';
import { actionNames } from '../shared/labels';
import type { PlanDialog } from './PlanDialogs';
import type { Access, Directory, Row } from '../shared/types';

export function PlanHeader({
  plan,
  directory,
  can,
  userId,
  open,
}: Access & {
  plan: Row;
  directory: Directory;
  open: (dialog: PlanDialog) => void;
}) {
  const editable = plan.status === 'draft' && planner(can);
  const progress = plan.tasks.length
    ? Math.round(
        plan.tasks.reduce((sum: number, t: Row) => sum + t.progress, 0) / plan.tasks.length,
      )
    : 0;
  const planActions = planActionsFor(plan, can, userId);

  return (
    <>
      <a className="restore-back" href="#restoration">
        Все планы восстановления
      </a>

      <div className="restore-plan-heading">
        <div>
          <h2>{plan.title}</h2>
          <p className="muted">
            {directory.districts.find((d) => d.id === plan.district_id)?.name || plan.district_id} · Редакция{' '}
            {plan.revision}
          </p>
        </div>

        <Status value={plan.status} />
      </div>

      <div className="restore-phase-ribbon" aria-label="Этапы плана">
        {['draft', 'submitted', 'approved', 'active', 'completed'].map((s, index) => (
          <div key={s} className={plan.status === s ? 'current' : ''}>
            <span aria-hidden="true">{index + 1}</span>
            <Status value={s} />
          </div>
        ))}
      </div>

      <div className="restore-plan-context">
        <div>
          <p>{plan.objective || 'Цель восстановления не указана.'}</p>
          <TaskProgress value={progress} />
        </div>

        <dl>
          <dt>Срок восстановления</dt>
          <dd>{date(plan.deadline)}</dd>
          <dt>Координатор</dt>
          <dd>
            {directory.members.find((m) => m.id === plan.coordinator_id)?.display_name || plan.coordinator_id || '—'}
          </dd>
        </dl>
      </div>

      <div className="restore-action-bar">
        {editable && (
          <>
            <button className="primary" onClick={() => open({ kind: 'task-edit' })}>
              Добавить работу
            </button>
            <button onClick={() => open({ kind: 'plan-edit' })}>Условия плана</button>
          </>
        )}

        {planActions.map((a, i) => (
          <button
            key={a}
            className={!editable && i === 0 ? 'primary' : ''}
            onClick={() => open({ kind: 'plan-action', action: a })}
          >
            {actionNames[a]}
          </button>
        ))}
        {planner(can) && plan.tasks.length > 0 && (
          <button onClick={() => open({ kind: 'template' })}>Сохранить как шаблон</button>
        )}
      </div>
    </>
  );
}
