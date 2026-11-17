import { date, Modal } from '../../ui';
import { type Row } from '../shared/types';
import { useData } from '../shared/queries';
import { QueryState } from '../shared/presentation';
import { download } from '../shared/format';

export function ApprovalSnapshot({
  planId,
  approvalId,
  close,
}: {
  planId: string;
  approvalId: string;
  close: () => void;
}) {
  const query = useData('/plans/' + planId + '/approvals/' + approvalId);

  return (
    <Modal title="Состав плана на момент решения" close={close}>
      <QueryState query={query}>
        {query.data && (
          <>
            <p>
              Редакция {query.data.revision} · {date(query.data.created_at)}
            </p>

            <h3>{query.data.snapshot.title}</h3>
            <p>{query.data.comment || 'Без комментария'}</p>
            <ul className="restore-plain-list">
              {query.data.snapshot.tasks.map((t: Row) => (
                <li key={t.id}>
                  <strong>
                    {t.sequence}. {t.title}
                  </strong>
                  <br />
                  {date(t.planned_start)} — {date(t.planned_end)}
                  <p className="muted">{t.instructions}</p>
                  <small>
                    Материалов: {t.requirements.length}. Предшественников: {t.dependencies.length}.
                  </small>
                </li>
              ))}
            </ul>

            <button
              onClick={() =>
                download(
                  new Blob([JSON.stringify(query.data, null, 2)], { type: 'application/json' }),
                  'approval-' + approvalId + '.json',
                )
              }
            >
              Скачать снимок решения
            </button>
          </>
        )}
      </QueryState>
    </Modal>
  );
}
