import { type Access, type Row } from './types';

export function planner(can: Access['can']) {
  return ['engineer', 'dispatcher', 'senior_dispatcher'].some(can);
}

export function resourceEditor(can: Access['can']) {
  return can('org_admin') || planner(can);
}

export function planActionsFor(plan: Row, can: Access['can'], userId: string): string[] {
  if (!planner(can)) return [];

  switch (plan.status) {
    case 'draft':
      return ['submit', 'cancel'];
    case 'submitted': {
      const independent =
        can('senior_dispatcher') && userId !== plan.author_id && userId !== plan.submitted_by;

      return [
        ...(independent ? ['approve'] : []),
        ...(can('senior_dispatcher') ? ['reject'] : []),
        'reopen',
        'cancel',
      ];
    }
    case 'approved':
      return ['start', 'reopen', 'cancel'];
    case 'active':
      return ['complete', 'cancel'];
    default:
      return [];
  }
}
