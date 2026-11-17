import { useEffect, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api, post, setOrganization, ApiError } from '../api';
import { ErrorMessage } from '../ui';
import { Brand } from './Brand';
import { Login } from '../auth/Login';
import { AppShell } from './AppShell';
import { PageContent } from './routes';
import type { CurrentUser } from './types';

export function App() {
  const query = useQueryClient();
  const me = useQuery({ queryKey: ['me'], queryFn: () => api<CurrentUser>('/api/me') });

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
  const preferred = org || localStorage.getItem('blackout:organization:' + me.data.user.id) || '';
  const selected = organizations.some((o) => o.id === preferred)
    ? preferred
    : organizations[0]?.id || '';

  setOrganization(selected);

  const membership = organizations.find((o) => o.id === selected);
  const can = (role: string) => membership?.roles?.includes(role) || false;

  const navigate = (p: string) => {
    location.hash = p;
    setPage(p);
  };

  const userId = me.data.user.id;
  const currentPage = me.data.user.must_change_password ? 'profile' : page;

  async function logout() {
    try {
      await post('/api/auth/logout', {});
      query.clear();
      location.reload();
    } catch (err) {
      setError(err);
    }
  }

  function selectOrganization(id: string) {
    setOrg(id);
    localStorage.setItem('blackout:organization:' + userId, id);
    setOrganization(id);
    query.invalidateQueries();
  }

  return (
    <AppShell
      user={me.data.user}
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
        user={me.data.user}
        can={can}
        allDistricts={!!membership?.all_districts}
        navigate={navigate}
      />
    </AppShell>
  );
}
