import { Link } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataTable from '../../components/data/DataTable';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import { formatUtc } from '../../format';
import type { Station } from '../../api/types';

export default function StationsPage() {
  const { api, operator } = useAuth();
  const { data, loading, error } = useApiData<Station[]>(() => api.listStations(), [api]);

  return (
    <>
      <DialogHeader
        title="Stations"
        subtitle="All water purification stations registered in the network."
      />
      <TerminalPanel
        title="Station registry"
      >
        <div className="wc-actions" style={{ marginTop: 0, marginBottom: '0.75rem' }}>
          <Link className="wc-option" to="/stations/new">
            <span className="wc-option-key">[+]</span> REGISTER NEW STATION
          </Link>
        </div>
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} /> : null}
        {data && data.length === 0 ? <EmptyState message="No stations registered yet." /> : null}
        {data && data.length > 0 ? (
          <DataTable<Station>
            caption="Stations visible to all operators"
            rowKey={(station) => station.id}
            columns={[
              {
                key: 'name',
                header: 'Name',
                render: (station) => <Link to={`/stations/${station.id}`}>{station.name}</Link>,
              },
              { key: 'region', header: 'Region', render: (station) => station.region },
              { key: 'intake', header: 'Intake', render: (station) => station.intakeType },
              {
                key: 'capacity',
                header: 'Capacity (L)',
                render: (station) => station.reservoirCapacityLiters.toLocaleString(),
              },
              {
                key: 'owner',
                header: 'Owner',
                render: (station) =>
                  station.owner.id === operator?.id ? (
                    <strong>{station.owner.callsign} (you)</strong>
                  ) : (
                    station.owner.callsign
                  ),
              },
              {
                key: 'created',
                header: 'Registered',
                render: (station) => formatUtc(station.createdAt),
              },
            ]}
            rows={data}
          />
        ) : null}
      </TerminalPanel>
    </>
  );
}
