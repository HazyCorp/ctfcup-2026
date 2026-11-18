import { useInfiniteQuery, useQuery } from '@tanstack/react-query';
import { useApi } from '../../api';
import { type Row, type Directory, type DirectoryKind } from './types';

export const root = '/api/restoration';

export function useData<T = Row>(path: string, enabled = true) {
  const { api, organizationId } = useApi();
  return useQuery<T>({
    queryKey: ['restoration', organizationId, path],
    queryFn: () => api(path.startsWith('/api/') ? path : root + path),
    enabled,
  });
}

function useOptions(kind: DirectoryKind, enabled: boolean) {
  const { api, organizationId } = useApi();
  const external = ['assets', 'incidents', 'districts', 'members'].includes(kind);
  return useInfiniteQuery({
    queryKey: ['restoration', organizationId, 'options', kind],
    enabled,
    initialPageParam: '',
    queryFn: ({ pageParam, signal }) => {
      const q = new URLSearchParams({ limit: '100', view: 'options' });
      if (external) q.set('kind', kind);
      if (pageParam) q.set('cursor', pageParam);
      return api<{ items: Row[]; next_cursor?: string }>(
        root + '/' + (external ? 'directory' : kind) + '?' + q, { signal },
      );
    },
    getNextPageParam: (page) => page.next_cursor,
  });
}

export function useDirectory(section: string): Directory {
  const planning = ['plan', 'plans', 'templates'].includes(section);
  const options = {
    districts: useOptions('districts', planning || section === 'resources'),
    members: useOptions('members', planning || section === 'resources'),
    incidents: useOptions('incidents', planning),
    assets: useOptions('assets', section === 'plan'),
    crews: useOptions('crews', section === 'plan'),
    vehicles: useOptions('vehicles', section === 'plan'),
    materials: useOptions('materials', section === 'plan' || section === 'stock'),
    warehouses: useOptions('warehouses', section === 'plan' || section === 'stock'),
  };
  const kinds = Object.keys(options) as DirectoryKind[];
  return {
    ...Object.fromEntries(kinds.map((kind) => [
      kind, options[kind].data?.pages.flatMap((page) => page.items) || [],
    ])) as Record<DirectoryKind, Row[]>,
    pages: Object.fromEntries(kinds.map((kind) => {
      const q = options[kind];
      return [kind, {
        error: q.error,
        pending: q.isFetching,
        next: q.hasNextPage ? () => void q.fetchNextPage() : undefined,
        retry: () => void (q.isFetchNextPageError ? q.fetchNextPage() : q.refetch()),
      }];
    })),
  };
}
