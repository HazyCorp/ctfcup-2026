import { Link, useParams } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type { RegionalReportFull, RegionalReportRow } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataList from '../../components/data/DataList';
import DataTable from '../../components/data/DataTable';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import { formatUtc } from '../../format';

export default function RegionalReportDetailPage() {
  const { reportId } = useParams();
  const id = Number(reportId);
  const { api } = useAuth();
  const { data, loading, error } = useApiData<RegionalReportFull>(
    () => api.getRegionalReport(id),
    [api, id],
  );

  return (
    <>
      <DialogHeader
        title={data ? `Regional report #${data.id}` : 'Regional report'}
        subtitle={data ? `Region: ${data.region}\nCompiled ${formatUtc(data.createdAt)}` : undefined}
      />
      {loading ? <LoadingState /> : null}
      {error ? <ErrorTranscript error={error} title="REPORT UNAVAILABLE" /> : null}
      {data ? (
        <TerminalPanel title="Report data">
          <DataList
            items={[
              { label: 'Region', value: data.region },
              {
                label: 'Source station',
                value: <Link to={`/stations/${data.sourceStationId}`}>#{data.sourceStationId}</Link>,
              },
              { label: 'Compiled', value: formatUtc(data.createdAt) },
            ]}
          />
          <h3 className="wc-panel-title" style={{ marginTop: '1rem' }}>
            Rows
          </h3>
          {data.rows.length === 0 ? (
            <EmptyState message="No matching telemetry rows for this region." />
          ) : (
            <DataTable<RegionalReportRow>
              rowKey={(row) => `${row.chipSerial}-${row.comment}-${row.turbidity}`}
              columns={[
                { key: 'station', header: 'Station', render: (row) => row.stationName },
                { key: 'serial', header: 'Chip serial', render: (row) => row.chipSerial },
                { key: 'settlement', header: 'Settlement', render: (row) => row.settlement },
                { key: 'comment', header: 'Comment', render: (row) => row.comment },
                { key: 'turbidity', header: 'Turbidity', render: (row) => row.turbidity },
              ]}
              rows={data.rows}
            />
          )}
        </TerminalPanel>
      ) : null}
    </>
  );
}
