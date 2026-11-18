import { useState } from 'react';
import { type Row } from '../types';

export function useDocumentAction(row: Row | undefined) {
  const [confirmation, setConfirmation] = useState<{
    document: Row;
    action: string;
    command: string;
  }>();
  const saved = confirmation?.document;
  const step = row?.steps?.[row.current_step];
  const savedStep = saved?.steps?.[saved.current_step];
  const stale =
    !!saved &&
    (!row ||
      !!row.pending_command ||
      row.id !== saved.id ||
      row.version !== saved.version ||
      row.status !== saved.status ||
      row.current_step !== saved.current_step ||
      step?.asset_id !== savedStep?.asset_id ||
      step?.action !== savedStep?.action ||
      step?.condition !== savedStep?.condition ||
      row.assignee_id !== saved.assignee_id ||
      row.asset_ids?.join(',') !== saved.asset_ids?.join(','));

  function choose(action: string) {
    if (row && !row.pending_command)
      setConfirmation({ document: row, action, command: crypto.randomUUID() });
  }

  return { confirmation, stale, choose, clear: () => setConfirmation(undefined) };
}
