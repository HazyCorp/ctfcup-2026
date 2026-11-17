import { date } from '../../ui';
import { Form } from '../shared/Form';
import { useOperation } from '../shared/useOperation';
import { eventNames } from '../shared/labels';
import type { PlanDialog } from './PlanDialogs';
import type { Access, Directory, Row } from '../shared/types';

export function PlanJournal({
  plan,
  directory,
  can,
  chooseTask,
  open,
}: {
  plan: Row;
  directory: Directory;
  can: Access['can'];
  chooseTask: (id: string) => void;
  open: (dialog: PlanDialog) => void;
}) {
  const id = plan.id;

  const operation = useOperation();

  return (
    <div className="restore-journal-layout">
      <section>
        {!['completed', 'cancelled'].includes(plan.status) &&
          ['engineer', 'dispatcher', 'senior_dispatcher', 'crew_lead'].some(can) && (
            <Form
              operation={operation}
              button="Отправить в журнал"
              submit={async (v) => {
                const r = await operation.run('/plans/' + id + '/comments', {
                  message: v.message,
                });

                if (r) {
                  const input = document.querySelector<HTMLTextAreaElement>('[name="message"]');

                  if (input) input.value = '';
                }
              }}
            >
              <label>
                Сообщение штаба
                <textarea name="message" required maxLength={4000} />
              </label>
            </Form>
          )}

        <div className="timeline">
          {plan.updates.map((u: Row) => (
            <article key={u.id}>
              <small>
                {date(u.created_at)} · {u.actor_name}
              </small>

              <h3>{eventNames[u.kind] || u.kind}</h3>
              {u.message && <p className="restore-prose">{u.message}</p>}
              {u.task_id && (
                <button className="text-button" onClick={() => chooseTask(u.task_id)}>
                  Открыть работу
                </button>
              )}
            </article>
          ))}
        </div>
      </section>

      <aside className="restore-approval-log">
        <h3>Решения по плану</h3>
        {plan.approvals.length ? (
          plan.approvals.map((a: Row) => (
            <article key={a.id}>
              <button
                className="text-button"
                onClick={() => open({ kind: 'approval', approvalId: a.id })}
              >
                Редакция {a.revision}:{' '}
                {
                  (
                    {
                      submitted: 'передана',
                      approved: 'согласована',
                      rejected: 'возвращена',
                      reopened: 'отозвана',
                    } as Record<string, string>
                  )[a.decision]
                }
              </button>

              <small>
                {date(a.created_at)} ·{' '}
                {directory.members.find((m) => m.id === a.actor_id)?.display_name}
              </small>

              <p>{a.comment}</p>
            </article>
          ))
        ) : (
          <p className="muted">Решений пока нет.</p>
        )}
      </aside>
    </div>
  );
}
