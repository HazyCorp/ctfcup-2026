import { Link } from 'react-router-dom';
import { useAuth } from '../auth/AuthContext';
import { useApiData } from '../hooks/useApiData';
import DialogHeader from '../components/layout/DialogHeader';
import TerminalPanel from '../components/layout/TerminalPanel';
import EntityStatus from '../components/data/EntityStatus';
import EmptyState from '../components/feedback/EmptyState';
import LoadingState from '../components/feedback/LoadingState';
import ErrorTranscript from '../components/feedback/ErrorTranscript';
import { formatUtc } from '../format';

export default function DashboardPage() {
  const { operator, api } = useAuth();
  const stations = useApiData(() => api.listStations(), [api]);
  const chips = useApiData(() => api.listChips(), [api]);
  const incidents = useApiData(() => api.listIncidents('OPEN'), [api]);
  const health = useApiData(() => api.health(), [api]);

  const ownStations = (stations.data ?? []).filter((s) => s.owner.id === operator?.id);
  const openIncidents = incidents.data ?? [];

  return (
    <>
      <DialogHeader
        title="Station Intelligence"
        subtitle={`Operator ${operator?.callsign ?? 'unknown'} connected.\nAwaiting instructions.`}
      />

      <TerminalPanel title="System status">
        {health.loading ? <LoadingState label="Checking backend health" /> : null}
        {health.error ? <ErrorTranscript error={health.error} title="BACKEND UNREACHABLE" /> : null}
        {health.data ? (
          <p>
            Backend uplink: <EntityStatus status={health.data.status === 'ok' ? 'ONLINE' : 'DEGRADED'} />
          </p>
        ) : null}
      </TerminalPanel>

      <div className="wc-grid-2">
        <TerminalPanel title="Your stations">
          {stations.loading ? <LoadingState /> : null}
          {stations.error ? <ErrorTranscript error={stations.error} /> : null}
          {stations.data && ownStations.length === 0 ? (
            <EmptyState message="No stations registered under your callsign." />
          ) : null}
          <ul>
            {ownStations.slice(0, 5).map((station) => (
              <li key={station.id}>
                <Link to={`/stations/${station.id}`}>{station.name}</Link>
                <span className="wc-faint"> — {station.region}</span>
              </li>
            ))}
          </ul>
          <div className="wc-actions">
            <Link className="wc-option" to="/stations/new">
              <span className="wc-option-key">[1]</span> REGISTER NEW STATION
            </Link>
          </div>
        </TerminalPanel>

        <TerminalPanel title="Your water chips">
          {chips.loading ? <LoadingState /> : null}
          {chips.error ? <ErrorTranscript error={chips.error} /> : null}
          {chips.data && chips.data.length === 0 ? (
            <EmptyState message="No water chips assigned to you yet." />
          ) : null}
          <ul>
            {(chips.data ?? []).slice(0, 5).map((chip) => (
              <li key={chip.id}>
                <Link to={`/chips/${chip.id}`}>{chip.serial}</Link>{' '}
                <EntityStatus status={chip.status} />
              </li>
            ))}
          </ul>
          <div className="wc-actions">
            <Link className="wc-option" to="/chips/new">
              <span className="wc-option-key">[2]</span> REGISTER NEW CHIP
            </Link>
          </div>
        </TerminalPanel>
      </div>

      <TerminalPanel title="Open incidents">
        {incidents.loading ? <LoadingState /> : null}
        {incidents.error ? <ErrorTranscript error={incidents.error} /> : null}
        {incidents.data && openIncidents.length === 0 ? (
          <EmptyState message="No open incidents. The station runs quiet." />
        ) : null}
        <ul>
          {openIncidents.slice(0, 5).map((incident) => (
            <li key={incident.id}>
              <Link to={`/incidents/${incident.id}`}>Incident #{incident.id}</Link>{' '}
              <span className="wc-muted">{incident.type}</span>{' '}
              <span className="wc-faint">{formatUtc(incident.createdAt)}</span>
            </li>
          ))}
        </ul>
        <div className="wc-actions">
          <Link className="wc-option" to="/incidents">
            <span className="wc-option-key">[3]</span> REVIEW INCIDENT LOG
          </Link>
        </div>
      </TerminalPanel>
    </>
  );
}
