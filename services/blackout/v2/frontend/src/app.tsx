import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useState } from 'react';
import { ApiError, useApi } from './api';
import { Login } from './auth/login';
import { Profile, Sessions } from './auth/profile';
import { Brand } from './components/brand';
import { LiveUpdates } from './components/live-updates';
import { pages } from './constants';
import { Assets } from './pages/assets';
import { Clients, Sources } from './pages/clients';
import { Diagnostics } from './pages/diagnostics';
import { Incidents } from './pages/incidents';
import { Members } from './pages/members';
import { Overview } from './pages/overview';
import { PlannedOutages } from './pages/planned-outages';
import { Shifts } from './pages/shifts';
import { Switching } from './pages/switching';
import { Topology } from './pages/topology';
import { Workorders } from './pages/workorders';
import { ErrorMessage } from './ui';
import {
  accessKey,
  RequestScope,
  sessionChanged,
  notifySessionChange,
  useSessionRevision,
} from './session';
import type { CurrentUser, Organization } from './types';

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
  const [org, setOrg] = useState('');
  const [revision, setRevision] = useState(0);
  const membership = current.organizations.find((o) => o.id === org) ?? current.organizations[0];

  return (
    <RequestScope
      key={accessKey(current.user, membership) + revision}
      organizationId={membership?.id}
      refreshIdentity={refreshIdentity}
      onReadDenied={() => setRevision((previous) => previous + 1)}
    >
      <Workspace current={current} membership={membership} selectOrganization={setOrg} />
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
  const userId = current.user.id;
  const currentPage = current.user.must_change_password ? 'profile' : page;
  const content =
    currentPage === 'overview' ? (
      <Overview navigate={navigate} />
    ) : currentPage === 'topology' ? (
      <Topology can={can} />
    ) : currentPage === 'assets' ? (
      <Assets can={can} />
    ) : currentPage === 'incidents' ? (
      <Incidents can={can} />
    ) : currentPage === 'workorders' || currentPage === 'crew' ? (
      <Workorders can={can} userId={userId} crew={currentPage === 'crew'} />
    ) : currentPage === 'switching' ? (
      <Switching can={can} userId={userId} />
    ) : currentPage === 'planned-outages' ? (
      <PlannedOutages can={can} />
    ) : currentPage === 'shifts' ? (
      <Shifts can={can} userId={userId} />
    ) : currentPage === 'members' ? (
      <Members can={can} userId={userId} allDistricts={!!membership?.all_districts} />
    ) : currentPage === 'clients' ? (
      <>
        <Clients can={can} />
        <Sources />
      </>
    ) : currentPage === 'diagnostics' ? (
      <Diagnostics />
    ) : (
      <>
        <Profile user={current.user} />
        {!current.user.must_change_password && <Sessions />}
      </>
    );

  async function logout() {
    try {
      await post('/api/auth/logout', {});
      sessionChanged();
    } catch (err) {
      setError(err);
    }
  }

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <Brand />
        <nav>
          {pages
            .filter(
              ([id]) =>
                (!['clients', 'diagnostics'].includes(id) || can('org_admin')) &&
                (id !== 'clients' || membership?.all_districts) &&
                (!current.user.must_change_password || id === 'profile'),
            )
            .map(([id, title]) => (
              <a key={id} href={'#' + id} aria-current={currentPage === id ? 'page' : undefined}>
                {title}
              </a>
            ))}
        </nav>
        <span className="sidebar-foot">Оперативный портал</span>
      </aside>
      <div className="workspace">
        <header className="topbar">
          <label className="org-label">
            Организация
            <select
              aria-label="Организация"
              value={selected}
              onChange={(e) => selectOrganization(e.target.value)}
            >
              {organizations.map((o) => (
                <option key={o.id} value={o.id}>
                  {o.name}
                </option>
              ))}
            </select>
          </label>
          <div className="account">
            <LiveUpdates organization={selected} />
            <span>{current.user.display_name || current.user.name || current.user.email}</span>
            <button onClick={logout}>Выйти</button>
          </div>
        </header>
        <main className="content">
          <ErrorMessage error={error} />
          <div>{content}</div>
        </main>
      </div>
    </div>
  );
}
