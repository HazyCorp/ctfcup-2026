import { useState } from 'react';
import { date, ErrorMessage } from '../../ui';
import { useData } from '../shared/queries';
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
  const [pages, setPages] = useState<string[]>([]);
  const cursor = pages[pages.length - 1];
  const history = useData('/plans/' + id + '/approvals?cursor=' + (cursor || ''), !!cursor);
  const page = cursor ? history.data : plan;
  const [updatePages, setUpdatePages] = useState<string[]>([]);
  const updateCursor = updatePages[updatePages.length - 1];
  const updates = useData('/plans/' + id + '/updates?' + new URLSearchParams({ cursor: updateCursor || '' }), !!updateCursor);
  const updatePage = updateCursor ? updates.data : plan;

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

        {updateCursor && updates.isPending && <p role="status">Загрузка сообщений…</p>}
        <div className="timeline">
          {updatePage?.updates.map((u: Row) => (
            <article key={u.id}>
              <small>
                {date(u.created_at)} · {u.actor_name || u.actor_id || 'Система'}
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
        <ErrorMessage error={updates.error} />
        {updateCursor && (
          <button type="button" onClick={() => setUpdatePages(updatePages.slice(0, -1))}>К новым сообщениям</button>
        )}
        {updatePage?.updates_next_cursor && (
          <button type="button" onClick={() => setUpdatePages([...updatePages, updatePage.updates_next_cursor])}>Более ранние сообщения</button>
        )}
      </section>

      <aside className="restore-approval-log">
        <h3>Решения по плану</h3>
        {page?.approvals.length ? (
          page.approvals.map((a: Row) => (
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
                {directory.members.find((m) => m.id === a.actor_id)?.display_name || a.actor_id}
              </small>

              <p>{a.comment}</p>
            </article>
          ))
        ) : (
          <p className="muted">{cursor ? (history.isFetching ? 'Загрузка решений…' : '') : 'Решений пока нет.'}</p>
        )}
        <ErrorMessage error={history.error} />
        {cursor && (
          <button type="button" onClick={() => setPages(pages.slice(0, -1))}>К новым решениям</button>
        )}
        {page?.approvals_next_cursor && (
          <button type="button" onClick={() => setPages([...pages, page.approvals_next_cursor])}>Ранее принятые решения</button>
        )}
      </aside>
    </div>
  );
}
