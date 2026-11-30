import { useEffect, useId, useRef, type ReactNode } from 'react';

export function ErrorMessage({ error }: { error: unknown }) {
  return error ? (
    <div role="alert" className="error">
      {error instanceof Error ? error.message : String(error)}
    </div>
  ) : null;
}

export function Modal({
  title,
  children,
  close,
}: {
  title: string;
  children: ReactNode;
  close: () => void;
}) {
  const ref = useRef<HTMLDivElement>(null);
  const titleId = useId();
  const closeRef = useRef(close);

  closeRef.current = close;

  useEffect(() => {
    const previous = document.activeElement as HTMLElement | null;

    ref.current?.querySelector<HTMLElement>('input,select,textarea,button')?.focus();

    function key(e: KeyboardEvent) {
      if (e.key === 'Escape') closeRef.current();

      if (e.key === 'Tab') {
        const items = Array.from(
          ref.current?.querySelectorAll<HTMLElement>('input,select,textarea,button,a[href]') || [],
        ).filter((e) => !e.hasAttribute('disabled'));
        const first = items[0];
        const last = items.at(-1);

        if (e.shiftKey && document.activeElement === first) {
          e.preventDefault();
          last?.focus();
        }

        if (!e.shiftKey && document.activeElement === last) {
          e.preventDefault();
          first?.focus();
        }
      }
    }

    document.addEventListener('keydown', key);

    return () => {
      document.removeEventListener('keydown', key);
      previous?.focus();
    };
  }, []);

  return (
    <div className="dialog-backdrop">
      <div className="dialog" role="dialog" aria-modal="true" aria-labelledby={titleId} ref={ref}>
        <div className="dialog-head">
          <h2 id={titleId}>{title}</h2>
          <button aria-label="Закрыть" onClick={close}>
            ×
          </button>
        </div>
        {children}
      </div>
    </div>
  );
}

const labels: Record<string, string> = {
  pending: 'Ожидает запуска',
  draft: 'Черновик',
  submitted: 'На согласовании',
  approved: 'Согласована',
  active: 'В работе',
  assigned: 'Назначен',
  accepted: 'Принят',
  in_progress: 'Выполняется',
  report_submitted: 'Отчёт получен',
  awaiting_report: 'Ожидает отчёт',
  awaiting_acceptance: 'Ожидает принятия',
  awaiting_restoration: 'Ожидает восстановления',
  completed: 'Завершён',
  closed: 'Закрыт',
  reported: 'Отчёт получен',
  scheduled: 'Запланировано',
  running: 'Выполняется',
  superseded: 'Архив',
  cancelled: 'Отменён',
  open: 'Открыта',
  resolved: 'Устранена',
  ready: 'Готов',
  failed: 'Ошибка',
  good: 'Достоверно',
  stale: 'Устарело',
  bad: 'Недостоверно',
  unknown: 'Нет данных',
  unavailable: 'Недоступен',
  uncertain: 'Недостоверно',
  invalid: 'Некорректно',
  published: 'Опубликована',
  normal: 'Штатно',
  high: 'Высокий',
  critical: 'Критический',
  low: 'Низкий',
  medium: 'Средний',
};

export function label(value: unknown): string {
  const s = String(value ?? '');

  return labels[s] || s || '—';
}

export function Badge({ value }: { value: unknown }) {
  const s = String(value);
  const tone = [
    'completed',
    'closed',
    'resolved',
    'approved',
    'ready',
    'good',
    'normal',
    'published',
  ].includes(s)
    ? 'green'
    : ['failed', 'critical', 'bad'].includes(s)
      ? 'red'
      : ['pending', 'stale', 'high', 'open', 'submitted'].includes(s)
        ? 'amber'
        : '';

  return <span className={`badge ${tone}`}>{label(value)}</span>;
}

export function date(value: unknown) {
  return value
    ? new Date(
        typeof value === 'number'
          ? value
          : /^\d{13}$/.test(String(value))
            ? Number(value)
            : String(value),
      ).toLocaleString('ru-RU', { dateStyle: 'short', timeStyle: 'short' })
    : '—';
}

export function Empty({ children }: { children: ReactNode }) {
  return <div className="empty">{children}</div>;
}

export function localDateTime(value: unknown): string {
  if (!value) return '';

  const d = new Date(String(value));

  return new Date(d.getTime() - d.getTimezoneOffset() * 60000).toISOString().slice(0, 16);
}
