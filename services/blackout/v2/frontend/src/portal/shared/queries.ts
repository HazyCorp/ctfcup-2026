import { useState } from 'react';
import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/react-query';
import { useApi } from '../../api';
import { type Row } from './types';

export function useRows(path: string) {
  const { api, organizationId } = useApi();
  return useQuery({
    queryKey: [organizationId, path],
    queryFn: () => api<{ items: Row[] }>(`/api/${path}`),
    refetchInterval: 15000,
  });
}

export function useHistoryRows(path: string, search?: string) {
  const { api, organizationId } = useApi();
  return useInfiniteQuery({
    queryKey: [organizationId, path, 'history', search],
    initialPageParam: '',
    queryFn: ({ pageParam, signal }) => {
      const query = new URLSearchParams({ limit: '50' });
      if (search) query.set('q', search);
      if (pageParam) query.set('cursor', pageParam);
      return api<{ items: Row[]; next_cursor?: string }>(
        `/api/${path}${path.includes('?') ? '&' : '?'}${query}`, { signal },
      );
    },
    getNextPageParam: (page) => page.next_cursor,
    select: (data) => ({ items: data.pages.flatMap((page) => page.items) }),
    refetchInterval: 15000,
  });
}

export function useArchivePage(path: string) {
  const { api, organizationId } = useApi();
  const scope = JSON.stringify([organizationId, path]);
  const [navigation, setNavigation] = useState({ scope, cursors: [''] });
  const cursors = navigation.scope === scope ? navigation.cursors : [''];
  const cursor = cursors[cursors.length - 1];
  const result = useQuery({
    queryKey: [organizationId, path, 'page', cursor],
    queryFn: ({ signal }) => {
      const params = new URLSearchParams({ limit: '50' });
      if (cursor) params.set('cursor', cursor);
      return api<{ items: Row[]; next_cursor?: string }>(
        `/api/${path}${path.includes('?') ? '&' : '?'}${params}`, { signal },
      );
    },
    refetchInterval: 15000,
  });
  const next = result.data?.next_cursor;
  return {
    ...result,
    firstPage: () => setNavigation({ scope, cursors: [''] }),
    previousPage: cursor ? () => setNavigation({ scope, cursors: cursors.slice(0, -1) }) : undefined,
    nextPage: next ? () => setNavigation({ scope, cursors: [...cursors, next] }) : undefined,
  };
}

export function useRow(path: string, id: string) {
  const { api, organizationId } = useApi();
  return useQuery({
    queryKey: [organizationId, path, id],
    queryFn: () => api<Row>(`/api/${path}/${id}`),
    refetchInterval: 5000,
  });
}

export function useSave() {
  const { refreshIdentity } = useApi();
  const query = useQueryClient();

  const [error, setError] = useState<unknown>();
  const [pending, setPending] = useState(false);

  return {
    error,
    pending,
    run: async (f: () => Promise<unknown>, done?: () => void) => {
      setError(null);
      setPending(true);

      try {
        await f();
        await Promise.all([refreshIdentity(), query.invalidateQueries()]);
        done?.();
      } catch (e) {
        setError(e);
      } finally {
        setPending(false);
      }
    },
  };
}
