import { Link } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type { ChipSummary } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataTable from '../../components/data/DataTable';
import EntityStatus from '../../components/data/EntityStatus';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';

export default function ChipsPage() {
  const { api } = useAuth();
  const { data, loading, error } = useApiData<ChipSummary[]>(() => api.listChips(), [api]);

  return (
    <>
      <DialogHeader title="Water chips" subtitle="Chips registered under your callsign." />
      <TerminalPanel title="Chip inventory">
        <div className="wc-actions" style={{ marginTop: 0, marginBottom: '0.75rem' }}>
          <Link className="wc-option" to="/chips/new">
            <span className="wc-option-key">[+]</span> REGISTER NEW CHIP
          </Link>
        </div>
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} /> : null}
        {data && data.length === 0 ? <EmptyState message="No chips in your inventory." /> : null}
        {data && data.length > 0 ? (
          <DataTable<ChipSummary>
            rowKey={(chip) => chip.id}
            columns={[
              {
                key: 'serial',
                header: 'Serial',
                render: (chip) => <Link to={`/chips/${chip.id}`}>{chip.serial}</Link>,
              },
              { key: 'model', header: 'Model', render: (chip) => chip.model },
              {
                key: 'status',
                header: 'Status',
                render: (chip) => <EntityStatus status={chip.status} />,
              },
              {
                key: 'station',
                header: 'Station',
                render: (chip) =>
                  chip.stationId !== null ? (
                    <Link to={`/stations/${chip.stationId}`}>#{chip.stationId}</Link>
                  ) : (
                    '—'
                  ),
              },
            ]}
            rows={data}
          />
        ) : null}
      </TerminalPanel>
    </>
  );
}
