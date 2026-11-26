import type { Access, Directory, Row } from '../shared/types';
import { PlanForm } from './PlanForm';
import { PlanAction } from './PlanAction';
import { ApprovalSnapshot } from './ApprovalSnapshot';
import { TaskForm } from '../tasks/TaskForm';
import { TaskAction } from '../tasks/TaskAction';
import { TaskDetail } from '../tasks/TaskDetail';
import { DeleteTask } from '../tasks/DeleteTask';
import { SaveTemplate } from '../templates/SaveTemplate';

export type PlanDialog =
  | { kind: 'plan-edit' | 'template' }
  | { kind: 'task-edit'; taskId?: string }
  | { kind: 'plan-action'; action: string }
  | { kind: 'task-action'; taskId: string; action: string }
  | { kind: 'task-delete' | 'task'; taskId: string }
  | { kind: 'approval'; approvalId: string };

type PlanDialogsProps = Access & {
  dialog: PlanDialog | null;
  plan: Row;
  directory: Directory;
  analysis?: Row;
  close: () => void;
  open: (dialog: PlanDialog) => void;
};

export function PlanDialogs({
  dialog,
  plan,
  directory,
  analysis,
  can,
  userId,
  close,
  open,
}: PlanDialogsProps) {
  if (!dialog) return null;

  const task = 'taskId' in dialog ? plan.tasks.find((t: Row) => t.id === dialog.taskId) : undefined;

  switch (dialog.kind) {
    case 'plan-edit':
      return (
        <PlanForm plan={plan} directory={directory} userId={userId} close={close} saved={close} />
      );
    case 'task-edit':
      return <TaskForm plan={plan} task={task} directory={directory} close={close} />;
    case 'plan-action':
      return <PlanAction plan={plan} action={dialog.action} close={close} />;
    case 'task-action':
      return task ? (
        <TaskAction
          plan={plan}
          task={task}
          action={dialog.action}
          directory={directory}
          close={close}
        />
      ) : null;
    case 'task-delete':
      return task ? <DeleteTask plan={plan} task={task} close={close} /> : null;
    case 'template':
      return <SaveTemplate plan={plan} close={close} />;
    case 'approval':
      return <ApprovalSnapshot planId={plan.id} approvalId={dialog.approvalId} close={close} />;
    case 'task':
      return task ? (
        <TaskDetail
          plan={plan}
          task={task}
          directory={directory}
          can={can}
          userId={userId}
          close={close}
          analysis={analysis?.tasks.find((t: Row) => t.id === task.id)}
          edit={() => open({ kind: 'task-edit', taskId: task.id })}
          remove={() => open({ kind: 'task-delete', taskId: task.id })}
          act={(action) => open({ kind: 'task-action', taskId: task.id, action })}
        />
      ) : null;
  }
}
