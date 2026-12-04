import { useEffect, useRef } from 'react';
import TerminalButton from '../forms/TerminalButton';

interface ConfirmDialogProps {
  open: boolean;
  title: string;
  message: string;
  confirmLabel?: string;
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

export default function ConfirmDialog({
  open,
  title,
  message,
  confirmLabel = 'Confirm',
  busy,
  onConfirm,
  onCancel,
}: ConfirmDialogProps) {
  const cancelRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (open) {
      cancelRef.current?.focus();
    }
  }, [open]);

  useEffect(() => {
    if (!open) {
      return;
    }
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        onCancel();
      }
    };
    document.addEventListener('keydown', onKey);
    return () => document.removeEventListener('keydown', onKey);
  }, [open, onCancel]);

  if (!open) {
    return null;
  }

  return (
    <div className="wc-dialog-backdrop" onClick={onCancel}>
      <div
        className="wc-dialog"
        role="dialog"
        aria-modal="true"
        aria-labelledby="wc-confirm-title"
        onClick={(event) => event.stopPropagation()}
      >
        <h2 id="wc-confirm-title">{title}</h2>
        <p className="wc-muted">{message}</p>
        <div className="wc-actions">
          <TerminalButton variant="danger" onClick={onConfirm} disabled={busy}>
            {busy ? 'Working…' : confirmLabel}
          </TerminalButton>
          <TerminalButton onClick={onCancel} disabled={busy} ref={cancelRef}>
            Cancel
          </TerminalButton>
        </div>
      </div>
    </div>
  );
}
