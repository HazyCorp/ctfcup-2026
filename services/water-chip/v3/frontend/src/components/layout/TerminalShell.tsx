import { useState, type ReactNode } from 'react';
import StationSidebar from './StationSidebar';

export default function TerminalShell({ children }: { children: ReactNode }) {
  const [collapsed, setCollapsed] = useState(false);
  return (
    <div className="wc-shell">
      <aside className={`wc-sidebar${collapsed ? ' wc-sidebar-collapsed' : ''}`}>
        <div className="wc-brand">
          WATERCHIP
          <small>STATION INTELLIGENCE</small>
        </div>
        <button
          type="button"
          className="wc-button wc-button-small wc-sidebar-toggle"
          onClick={() => setCollapsed((value) => !value)}
          aria-expanded={!collapsed}
        >
          {collapsed ? 'Show station panel' : 'Hide station panel'}
        </button>
        <div className="wc-sidebar-body">
          <StationSidebar />
        </div>
        <div className="wc-sidebar-footer">WATERCHIP NETWORK // v2</div>
      </aside>
      <main className="wc-main">{children}</main>
    </div>
  );
}
