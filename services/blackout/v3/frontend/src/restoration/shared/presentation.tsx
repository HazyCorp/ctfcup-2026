import { type ReactNode } from 'react';
import { ErrorMessage } from '../../ui';
import type { Directory, DirectoryKind } from './types';
import { stateNames } from './labels';

export function Status({ value }: { value: string }) {
  const tone = ['completed', 'ready', 'approved'].includes(value)
    ? 'green'
    : ['blocked', 'critical'].includes(value)
      ? 'red'
      : ['submitted', 'review', 'maintenance', 'high'].includes(value)
        ? 'amber'
        : '';

  return <span className={'badge ' + tone}>{stateNames[value] || value}</span>;
}

export function QueryState({
  query,
  children,
}: {
  query: { isPending: boolean; error: unknown };
  children: ReactNode;
}) {
  if (query.isPending)
    return (
      <p role="status" className="muted">
        Загружаем данные…
      </p>
    );

  if (query.error) return <ErrorMessage error={query.error} />;

  return <>{children}</>;
}

export function TaskProgress({ value, text = true }: { value: number; text?: boolean }) {
  return (
    <span className="restore-progress">
      <progress value={value} max={100} aria-label="Готовность работы" />
      {text && <span>{value}%</span>}
    </span>
  );
}

const directoryNames: Record<DirectoryKind, string> = {
  districts: 'районы', members: 'сотрудники', assets: 'оборудование', incidents: 'аварии',
  crews: 'бригады', vehicles: 'техника', materials: 'материалы', warehouses: 'склады',
};

export function DirectoryChoices({ directory, kinds }: { directory: Directory; kinds: DirectoryKind[] }) {
  return <>{kinds.map((kind) => {
    const page = directory.pages[kind];
    if (!page?.next && !page?.error) return null;
    return (
      <div key={kind}>
        <ErrorMessage error={page.error} />
        <button type="button" disabled={page.pending} onClick={page.error ? page.retry : page.next}>
          {page.error ? 'Повторить загрузку' : 'Загрузить ещё'} · {directoryNames[kind]}
        </button>
      </div>
    );
  })}</>;
}
