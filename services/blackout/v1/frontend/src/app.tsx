import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { api, ApiError, post, setOrganization } from './api';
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

export function App() {
  const query = useQueryClient();
  const me = useQuery({ queryKey: ['me'], queryFn: () => api('/api/me') });
  const [org, setOrg] = useState('');
  const [page, setPage] = useState(location.hash.slice(1) || 'overview');

  useEffect(() => {
    const handler = () => setPage(location.hash.slice(1) || 'overview');

    window.addEventListener('hashchange', handler);

    return () => window.removeEventListener('hashchange', handler);
  }, []);
  const [error, setError] = useState<unknown>();

  if (me.isPending)
    return (
      <main className="startup">
        <Brand />
        <p role="status">Подключаемся к диспетчерской…</p>
      </main>
    );

  if (me.error instanceof ApiError && me.error.status === 401) return <Login />;

  if (me.error)
    return (
      <main className="startup">
        <Brand />
        <h1>Не удалось подключиться</h1>
        <ErrorMessage error={me.error} />
        <button onClick={() => me.refetch()}>Повторить</button>
      </main>
    );

  const organizations = me.data?.organizations ?? [];
  const selected = organizations.some((o: any) => o.id === org) ? org : organizations[0]?.id || '';

  setOrganization(selected);
  const membership = organizations.find((o: any) => o.id === selected);
  const can = (role: string) => membership?.roles?.includes(role) || false;
  const navigate = (p: string) => {
    location.hash = p;
    setPage(p);
  };
  const userId = me.data.user.id;
  const currentPage = me.data.user.must_change_password ? 'profile' : page;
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
        <Profile user={me.data.user} />
        {!me.data.user.must_change_password && <Sessions />}
      </>
    );

  async function logout() {
    try {
      await post('/api/auth/logout', {});
      query.clear();
      location.reload();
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
                (!me.data.user.must_change_password || id === 'profile'),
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
              onChange={(e) => {
                setOrg(e.target.value);
                setOrganization(e.target.value);
                query.invalidateQueries();
              }}
            >
              {organizations.map((o: any) => (
                <option key={o.id} value={o.id}>
                  {o.name}
                </option>
              ))}
            </select>
          </label>
          <div className="account">
            <LiveUpdates organization={selected} />
            <span>
              {me.data?.user?.display_name || me.data?.user?.name || me.data?.user?.email}
            </span>
            <button onClick={logout}>Выйти</button>
          </div>
        </header>
        <main className="content">
          <ErrorMessage error={error} />
          <div key={selected}>{content}</div>
        </main>
      </div>
    </div>
  );
}
