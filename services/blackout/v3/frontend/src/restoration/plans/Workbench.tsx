import { useState } from 'react';
import { ErrorMessage } from '../../ui';
import type { Access, Directory } from '../shared/types';
import { QueryState } from '../shared/presentation';
import { useData } from '../shared/queries';
import { PlanHeader } from './PlanHeader';
import { PlanJournal } from './PlanJournal';
import { PlanDialogs, type PlanDialog } from './PlanDialogs';
import { TaskList } from '../tasks/TaskList';
import { Ledger } from '../stock/Ledger';
import { Readiness } from './Readiness';
import { CriticalPath } from './Schedule';
import { PlanReport } from '../reports/PlanReport';

const tabs = [
  ['tasks', 'Работы'],
  ['analysis', 'Готовность и сроки'],
  ['journal', 'Журнал штаба'],
  ['ledger', 'Материалы'],
  ['report', 'Итоговый отчёт'],
];

export function Workbench({
  id,
  directory,
  can,
  userId,
}: Access & { id: string; directory: Directory }) {
  const query = useData('/plans/' + id);
  const readiness = useData('/plans/' + id + '/analysis');

  const [tab, setTab] = useState('tasks');
  const [dialog, setDialog] = useState<PlanDialog | null>(null);

  const plan = query.data;
  const analysis = readiness.data;
  const close = () => setDialog(null);
  const chooseTask = (taskId: string) => setDialog({ kind: 'task', taskId });

  if (!plan)
    return (
      <QueryState query={query}>
        <></>
      </QueryState>
    );

  return (
    <>
      <PlanHeader plan={plan} directory={directory} can={can} userId={userId} open={setDialog} />
      <div className="restore-tabs" aria-label="Разделы плана">
        {tabs.map(([key, title]) => (
          <button key={key} aria-pressed={tab === key} onClick={() => setTab(key)}>
            {title}
            {key === 'analysis' && analysis && !analysis.ready && (
              <span className="restore-count">{analysis.issues.length}</span>
            )}
          </button>
        ))}
      </div>

      {tab === 'tasks' && (
        <TaskList plan={plan} directory={directory} analysis={analysis} chooseTask={chooseTask} />
      )}
      {tab === 'analysis' && (
        <QueryState query={readiness}>
          {analysis && (
            <>
              <Readiness analysis={analysis} selectTask={chooseTask} />
              <CriticalPath plan={plan} analysis={analysis} selectTask={chooseTask} />
            </>
          )}
        </QueryState>
      )}
      {tab === 'ledger' && <Ledger planId={id} />}
      {tab === 'report' && <PlanReport planId={id} />}
      {tab === 'journal' && (
        <PlanJournal
          key={id}
          plan={plan}
          directory={directory}
          can={can}
          chooseTask={chooseTask}
          open={setDialog}
        />
      )}

      <ErrorMessage error={query.error} />
      <PlanDialogs
        dialog={dialog}
        plan={plan}
        directory={directory}
        analysis={analysis}
        can={can}
        userId={userId}
        close={close}
        open={setDialog}
      />
    </>
  );
}
