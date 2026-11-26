import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useApi } from '../../api';
import { type Row } from './types';

type Page = {
  items: Row[];
  truncated: boolean;
  as_of: string;
  counts?: { assets: number; incidents: number; workorders: number; stale: number; next_stale_at: string | null };
  attention?: Row[];
};

export function stale(row: Row, now: number) {
  return row.stale || Math.min(Date.parse(row.received_at), Date.parse(row.measured_at)) + 30000 < now;
}

export function useCurrentTelemetry(overview = false) {
  const { api, organizationId } = useApi();
  const path = overview ? 'telemetry?view=overview' : 'telemetry';
  const query = useQuery({
    queryKey: [organizationId, path, 'current'],
    queryFn: async () => {
      const started = performance.now();
      const page = await api<Page>('/api/' + path);
      return { ...page, started };
    },
    refetchInterval: 15000,
  });
  const [tick, setTick] = useState(() => performance.now());
  useEffect(() => {
    const timer = window.setInterval(() => setTick(performance.now()), 1000);
    return () => window.clearInterval(timer);
  }, []);
  const page = query.data;
  const now = page ? Date.parse(page.as_of) + Math.max(0, tick - page.started) : 0;
  const available = !!page && !query.isError && query.fetchStatus !== 'paused';
  let staleCount: number | undefined;
  if (available && page.counts) {
    if (!page.truncated) staleCount = page.items.filter((r) => stale(r, now)).length;
    else if (!page.counts.next_stale_at || Date.parse(page.counts.next_stale_at) >= now)
      staleCount = page.counts.stale;
  }
  return { page, now, available, staleCount, error: query.error, loading: query.isPending };
}
