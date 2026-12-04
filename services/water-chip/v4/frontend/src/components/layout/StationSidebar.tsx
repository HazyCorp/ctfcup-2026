import { useEffect, useState } from 'react';
import { NavLink } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import EntityStatus from '../data/EntityStatus';

export default function StationSidebar() {
  const { operator, logout, api } = useAuth();
  const [health, setHealth] = useState<string>('CHECKING');

  useEffect(() => {
    let cancelled = false;
    api
      .health()
      .then((res) => {
        if (!cancelled) setHealth(res.status === 'ok' ? 'ONLINE' : 'DEGRADED');
      })
      .catch(() => {
        if (!cancelled) setHealth('OFFLINE');
      });
    return () => {
      cancelled = true;
    };
  }, [api]);

  return (
    <>
      <img className="wc-chip-diagram" src="/chip-diagram.svg" alt="Water chip schematic" />
      <dl className="wc-sidebar-section">
        <dt>Operator</dt>
        <dd>{operator?.callsign ?? '—'}</dd>
        <dt>Uplink</dt>
        <dd>
          <EntityStatus status={health} />
        </dd>
      </dl>
      <nav className="wc-nav" aria-label="Station sections">
        <NavLink to="/" end className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}>
          Dashboard
        </NavLink>
        <NavLink to="/stations" className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}>
          Stations
        </NavLink>
        <NavLink to="/chips" className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}>
          Water chips
        </NavLink>
        <NavLink to="/firmware" className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}>
          Firmware
        </NavLink>
        <NavLink to="/incidents" className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}>
          Incidents
        </NavLink>
        <NavLink to="/telemetry/search" className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}>
          Telemetry search
        </NavLink>
        <NavLink to="/reports/regional" className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}>
          Regional reports
        </NavLink>
        <NavLink
          to="/calibration-profiles"
          className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}
        >
          Calibration
        </NavLink>
        <NavLink to="/exports" className={({ isActive }) => (isActive ? 'wc-nav-active' : '')}>
          Exports
        </NavLink>
      </nav>
      <div>
        <button type="button" className="wc-option" onClick={() => void logout()}>
          <span className="wc-option-key">[0]</span> LOG OFF STATION
        </button>
      </div>
    </>
  );
}
