import { useQuery } from '@tanstack/react-query';
import { useApi } from '../../api';
import { type Row, type Directory } from './types';

export const root = '/api/restoration';

export function useData<T = Row>(path: string, enabled = true) {
  const { api, organizationId } = useApi();
  return useQuery<T>({
    queryKey: ['restoration', organizationId, path],
    queryFn: () => api(path.startsWith('/api/') ? path : root + path),
    enabled,
  });
}

export function useDirectory() {
  const { api, organizationId } = useApi();
  const paths = [
    '/api/districts',
    '/api/members',
    root + '/crews',
    root + '/vehicles',
    root + '/materials',
    root + '/warehouses',
    '/api/assets',
    '/api/incidents',
  ];

  const query = useQuery<Directory>({
    queryKey: ['restoration', organizationId, 'directory'],
    queryFn: async () => {
      const results = await Promise.all(paths.map((path) => api<{ items: Row[] }>(path)));

      return Object.fromEntries(
        [
          'districts',
          'members',
          'crews',
          'vehicles',
          'materials',
          'warehouses',
          'assets',
          'incidents',
        ].map((key, index) => [key, results[index].items]),
      ) as Directory;
    },
  });

  return query;
}
