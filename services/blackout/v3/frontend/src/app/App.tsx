import { useCallback, useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError, useApi } from '../api';
import { ErrorMessage } from '../ui';
import { Brand } from './Brand';
import { Login } from '../auth/Login';
import { AppShell } from './AppShell';
import { PageContent } from './routes';
import type { CurrentUser, Organization } from './types';
import {
  accessKey,
  RequestScope,
  sessionChanged,
  notifySessionChange,
  useSessionRevision,
} from '../session';

export function App() {
  const revision = useSessionRevision();
  return (
    <RequestScope key={revision}>
      <Session />
    </RequestScope>
  );
}

function Session() {
  const query = useQueryClient();
  const { api } = useApi();
  const me = useQuery({
    queryKey: ['me'],
    queryFn: async ({ signal }) => {
      try {
        return await api<CurrentUser>('/api/me', { signal });
      } catch (error) {
        if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
          if (query.getQueryData(['me'])) notifySessionChange();
          return null;
        }
        throw error;
      }
    },
    refetchInterval: 15000,
    refetchOnWindowFocus: 'always',
  });

  if (me.isPending)
    return (
      <main className="startup">
        <Brand />
        <p role="status">Подключаемся к диспетчерской…</p>
      </main>
    );

  if (me.data === null) return <Login />;
  if (!me.data)
    return (
      <main className="startup">
        <Brand />
        <h1>Не удалось подключиться</h1>
        <ErrorMessage error={me.error} />
        <button onClick={() => me.refetch()}>Повторить</button>
      </main>
    );

  return <Account key={me.data.user.id} current={me.data} />;
}

function Account({ current }: { current: CurrentUser }) {
  const query = useQueryClient();
  const refreshIdentity = useCallback(
    () => query.invalidateQueries({ queryKey: ['me'] }, { cancelRefetch: false }),
    [query],
  );
  const preferenceKey = 'blackout:organization:' + current.user.id;
  const [org, setOrg] = useState(() => {
    try {
      return window.localStorage.getItem(preferenceKey) ?? '';
    } catch {
      return '';
    }
  });
  const [revision, setRevision] = useState(0);
  const membership = current.organizations.find((o) => o.id === org) ?? current.organizations[0];

  function selectOrganization(id: string) {
    setOrg(id);
    try {
      window.localStorage.setItem(preferenceKey, id);
    } catch {
      // The in-memory selection remains available when storage is disabled.
    }
  }

  return (
    <RequestScope
      key={accessKey(current.user, membership) + revision}
      organizationId={membership?.id}
      refreshIdentity={refreshIdentity}
      onReadDenied={() => setRevision((previous) => previous + 1)}
    >
      <Workspace
        current={current}
        membership={membership}
        selectOrganization={selectOrganization}
      />
    </RequestScope>
  );
}

function Workspace({
  current,
  membership,
  selectOrganization,
}: {
  current: CurrentUser;
  membership?: Organization;
  selectOrganization: (id: string) => void;
}) {
  const { post, organizationId: selected } = useApi();
  const organizations = current.organizations;
  const [page, setPage] = useState(location.hash.slice(1) || 'overview');

  useEffect(() => {
    const handler = () => setPage(location.hash.slice(1) || 'overview');

    window.addEventListener('hashchange', handler);

    return () => window.removeEventListener('hashchange', handler);
  }, []);

  const [error, setError] = useState<unknown>();

  const can = (role: string) => membership?.roles?.includes(role) || false;

  const navigate = (p: string) => {
    location.hash = p;
    setPage(p);
  };

  const currentPage = current.user.must_change_password ? 'profile' : page;

  async function logout() {
    try {
      await post('/api/auth/logout', {});
      sessionChanged();
    } catch (err) {
      setError(err);
    }
  }

  return (
    <AppShell
      user={current.user}
      organizations={organizations}
      organizationId={selected}
      page={currentPage}
      allDistricts={!!membership?.all_districts}
      can={can}
      error={error}
      onOrganizationChange={selectOrganization}
      logout={logout}
    >
      <PageContent
        page={currentPage}
        user={current.user}
        can={can}
        allDistricts={!!membership?.all_districts}
        navigate={navigate}
      />
    </AppShell>
  );
}
