import type { ReactNode } from 'react';
import { ErrorMessage } from '../ui';
import { pages } from './navigation';
import { Brand } from './Brand';
import { LiveUpdates } from './LiveUpdates';
import type { User, Organization } from './types';

type AppShellProps = {
  user: User;
  organizations: Organization[];
  organizationId: string;
  page: string;
  allDistricts: boolean;
  can: (role: string) => boolean;
  error: unknown;
  onOrganizationChange: (id: string) => void;
  logout: () => Promise<void>;
  children: ReactNode;
};

export function AppShell({
  user,
  organizations,
  organizationId,
  page,
  allDistricts,
  can,
  error,
  onOrganizationChange,
  logout,
  children,
}: AppShellProps) {
  return (
    <div className="app-shell">
      <aside className="sidebar">
        <Brand />
        <nav>
          {pages
            .filter(
              ([id]) =>
                (!['clients', 'diagnostics'].includes(id) || can('org_admin')) &&
                (id !== 'clients' || allDistricts) &&
                (!user.must_change_password || id === 'profile'),
            )
            .map(([id, title]) => (
              <a
                key={id}
                href={'#' + id}
                aria-current={
                  page === id || (id === 'restoration' && page.startsWith('restoration/'))
                    ? 'page'
                    : undefined
                }
              >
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
              value={organizationId}
              onChange={(e) => onOrganizationChange(e.target.value)}
            >
              {organizations.map((o: any) => (
                <option key={o.id} value={o.id}>
                  {o.name}
                </option>
              ))}
            </select>
          </label>

          <div className="account">
            <LiveUpdates organization={organizationId} />
            <span>{user.display_name || user.name || user.email}</span>
            <button onClick={logout}>Выйти</button>
          </div>
        </header>

        <main className="content">
          <ErrorMessage error={error} />
          <div key={organizationId}>{children}</div>
        </main>
      </div>
    </div>
  );
}
