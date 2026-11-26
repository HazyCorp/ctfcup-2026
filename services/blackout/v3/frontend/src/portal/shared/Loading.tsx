import { ErrorMessage } from '../../ui';

export function Loading({ q }: { q: any }) {
  return (
    <>
      {q.isPending && <p role="status">Загрузка…</p>}
      <ErrorMessage error={q.error} />
    </>
  );
}

export function OlderRecords({ query }: {
  query: { hasNextPage: boolean; isFetching: boolean; fetchNextPage: () => Promise<unknown> };
}) {
  return query.hasNextPage && (
    <button type="button" disabled={query.isFetching} onClick={() => void query.fetchNextPage()}>
      Загрузить более ранние записи
    </button>
  );
}

export function ArchivePages({ query, label, chronological = true }: {
  query: { previousPage?: () => void; nextPage?: () => void };
  label: string;
  chronological?: boolean;
}) {
  return (query.previousPage || query.nextPage) && (
    <nav className="actions" aria-label={label}>
      {query.previousPage && <button type="button" onClick={query.previousPage}>{chronological ? 'Более новые записи' : 'Назад'}</button>}
      {query.nextPage && <button type="button" onClick={query.nextPage}>{chronological ? 'Более ранние записи' : 'Далее'}</button>}
    </nav>
  );
}
