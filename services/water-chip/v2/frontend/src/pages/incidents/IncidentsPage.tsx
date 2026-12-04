import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import { INCIDENT_STATUSES, type Incident } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import TerminalSelect from '../../components/forms/TerminalSelect';
import DataTable from '../../components/data/DataTable';
import EntityStatus from '../../components/data/EntityStatus';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import { formatUtc } from '../../format';

export default function IncidentsPage() {
  const { api } = useAuth();
  const [status, setStatus] = useState('');
  const { data, loading, error } = useApiData<Incident[]>(
    () => api.listIncidents(status || undefined),
    [api, status],
  );

  return (
    <>
      <DialogHeader title="Incident log" subtitle="Incidents raised against your chips." />
      <TerminalPanel title="Filters">
        <div className="wc-filters">
          <TerminalSelect
            label="Status"
            options={INCIDENT_STATUSES.map((s) => ({ value: s, label: s }))}
            placeholder="All statuses"
            value={status}
            onChange={(event) => setStatus(event.target.value)}
          />
        </div>
      </TerminalPanel>
      <TerminalPanel title="Incidents">
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} /> : null}
        {data && data.length === 0 ? <EmptyState message="No incidents match the filter." /> : null}
        {data && data.length > 0 ? (
          <DataTable<Incident>
            rowKey={(incident) => incident.id}
            columns={[
              {
                key: 'id',
                header: 'Incident',
                render: (incident) => <Link to={`/incidents/${incident.id}`}>#{incident.id}</Link>,
              },
              { key: 'type', header: 'Type', render: (incident) => incident.type },
              {
                key: 'status',
                header: 'Status',
                render: (incident) => <EntityStatus status={incident.status} />,
              },
              {
                key: 'chip',
                header: 'Chip',
                render: (incident) => <Link to={`/chips/${incident.chipId}`}>#{incident.chipId}</Link>,
              },
              {
                key: 'report',
                header: 'Report',
                render: (incident) =>
                  incident.reportId !== null ? (
                    <Link to={`/diagnostics/${incident.reportId}`}>#{incident.reportId}</Link>
                  ) : (
                    '—'
                  ),
              },
              { key: 'created', header: 'Raised', render: (incident) => formatUtc(incident.createdAt) },
              {
                key: 'resolved',
                header: 'Resolved',
                render: (incident) => (incident.resolvedAt ? formatUtc(incident.resolvedAt) : '—'),
              },
            ]}
            rows={data}
          />
        ) : null}
      </TerminalPanel>
    </>
  );
}
