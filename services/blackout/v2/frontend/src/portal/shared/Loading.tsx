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
    <button disabled={query.isFetching} onClick={() => void query.fetchNextPage()}>
      Загрузить более ранние записи
    </button>
  );
}
