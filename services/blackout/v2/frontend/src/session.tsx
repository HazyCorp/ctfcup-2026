import { QueryCache, QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useLayoutEffect, useRef, useState, useSyncExternalStore, type ReactNode } from 'react';
import { ApiContext, ApiError, createApi } from './api';
import type { User, Organization } from './app/types';

const sessionEvent = 'blackout:session';
const sessionChannel = (() => {
  try {
    return new BroadcastChannel(sessionEvent);
  } catch {
    return null;
  }
})();
let lastNotification: string | null = null;
let revision = 0;

function forgetSession() {
  revision++;
  window.dispatchEvent(new Event(sessionEvent));
}

function receiveSessionChange(message: unknown) {
  if (typeof message !== 'string') return;
  // Older tabs broadcast "changed" without an event ID.
  if (message !== 'changed' && message === lastNotification) return;
  lastNotification = message;
  forgetSession();
}

sessionChannel?.addEventListener('message', (event) => receiveSessionChange(event.data));
window.addEventListener('storage', (event) => {
  if (event.key === sessionEvent) receiveSessionChange(event.newValue);
});
window.addEventListener('pageshow', (event) => {
  if (event.persisted) forgetSession();
});

export function notifySessionChange() {
  // The marker carries no user or session data.
  const message = Math.random().toString(36).slice(2);
  try {
    sessionChannel?.postMessage(message);
  } catch {
    // A suspended or restricted channel can still synchronize through storage.
  }
  try {
    window.localStorage.setItem(sessionEvent, message);
  } catch {
    // Storage is optional; focus and periodic identity checks also revalidate the session.
  }
}

export function sessionChanged() {
  forgetSession();
  notifySessionChange();
}

function subscribe(listener: () => void) {
  window.addEventListener(sessionEvent, listener);
  return () => window.removeEventListener(sessionEvent, listener);
}

export function useSessionRevision() {
  return useSyncExternalStore(subscribe, () => revision);
}

export function accessKey(user: User, membership?: Organization) {
  return JSON.stringify([
    user.id,
    user.must_change_password,
    membership?.id,
    membership?.all_districts,
    [...(membership?.roles ?? [])].sort(),
    membership?.all_districts ? [] : [...(membership?.district_ids ?? [])].sort(),
  ]);
}

export function RequestScope({
  children,
  organizationId = '',
  refreshIdentity,
  onReadDenied,
}: {
  children: ReactNode;
  organizationId?: string;
  refreshIdentity?: () => Promise<void>;
  onReadDenied?: () => void;
}) {
  const [scope] = useState(() => {
    const abort = new AbortController();
    const api = createApi(
      organizationId,
      abort.signal,
      (status) => {
        if (!refreshIdentity) return;
        if (status === 401) sessionChanged();
        else void refreshIdentity();
      },
      refreshIdentity ?? (() => Promise.resolve()),
    );

    const client = new QueryClient({
      defaultOptions: { queries: { retry: false, refetchOnWindowFocus: true, staleTime: 5000 } },
      queryCache: new QueryCache({
        onError(error, query) {
          // A previously readable document can move out of the employee's district.
          // Its contents may also be held by an open form or another query.
          if (
            !abort.signal.aborted &&
            query.state.data !== undefined &&
            error instanceof ApiError &&
            (error.status === 403 || error.status === 404)
          )
            onReadDenied?.();
        },
      }),
    });
    return { abort, api, client };
  });

  const mounted = useRef(false);
  useLayoutEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
      // StrictMode immediately mounts the same scope again during its effect check.
      queueMicrotask(() => {
        if (mounted.current) return;
        scope.abort.abort();
        scope.client.clear();
      });
    };
  }, [scope]);

  return (
    <ApiContext.Provider value={scope.api}>
      <QueryClientProvider client={scope.client}>{children}</QueryClientProvider>
    </ApiContext.Provider>
  );
}
