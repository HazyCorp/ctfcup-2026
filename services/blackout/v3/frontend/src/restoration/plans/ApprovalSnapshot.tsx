import { useState } from 'react';
import { useApi } from '../../api';
import { date, ErrorMessage, Modal } from '../../ui';
import { type Row } from '../shared/types';
import { root, useData } from '../shared/queries';
import { QueryState } from '../shared/presentation';
import { download, quantity, requirementLabel } from '../shared/format';

function SnapshotMaterials({ path, task, recorded }: { path: string; task: Row; recorded: boolean }) {
  const [open, setOpen] = useState(false);
  const labels = useData(path + '?labels_for=' + task.id, open && recorded);
  return (
    <details onToggle={(event) => setOpen(event.currentTarget.open)}>
      <summary>Материалы в снимке ({task.requirements.length})</summary>
      {open && (recorded && !labels.data ? <QueryState query={labels}>{null}</QueryState> : (
        <ul>
          {task.requirements.map((r: Row) => (
            <li key={r.id}>{requirementLabel({ ...r, ...labels.data?.labels[r.id] })} · {quantity(r.quantity)}</li>
          ))}
        </ul>
      ))}
    </details>
  );
}

export function ApprovalSnapshot({
  planId,
  approvalId,
  close,
}: {
  planId: string;
  approvalId: string;
  close: () => void;
}) {
  const path = '/plans/' + planId + '/approvals/' + approvalId;
  const query = useData(path);
  const { api } = useApi();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>();

  async function saveSnapshot() {
    if (!query.data) return;
    setBusy(true);
    setError(undefined);
    try {
      const { has_stock_labels, ...decision } = query.data;
      if (has_stock_labels) {
        const labels: Row = {};
        for (const task of decision.snapshot.tasks) {
          if (task.requirements.length)
            labels[task.id] = (await api(root + path + '?labels_for=' + task.id)).labels;
        }
        decision.stock_labels = labels;
      }
      download(new Blob([JSON.stringify(decision, null, 2)], { type: 'application/json' }), 'approval-' + approvalId + '.json');
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }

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
                  <small>Предшественников: {t.dependencies.length}.</small>
                  {t.requirements.length > 0 && (
                    <SnapshotMaterials path={path} task={t} recorded={query.data.has_stock_labels} />
                  )}
                </li>
              ))}
            </ul>

            <ErrorMessage error={error} />
            <button disabled={busy} onClick={saveSnapshot}>
              {busy ? 'Готовим снимок…' : 'Скачать снимок решения'}
            </button>
          </>
        )}
      </QueryState>
    </Modal>
  );
}
