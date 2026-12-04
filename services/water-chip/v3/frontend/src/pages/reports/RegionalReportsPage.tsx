import { Link } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type { RegionalReportSummary } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataTable from '../../components/data/DataTable';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import { formatUtc } from '../../format';

export default function RegionalReportsPage() {
  const { api } = useAuth();
  const { data, loading, error } = useApiData(() => api.listRegionalReports(), [api]);
  const reports = data?.reports ?? [];

  return (
    <>
      <DialogHeader
        title="Regional water reports"
        subtitle="Aggregated water quality reports for your stations' regions."
      />
      <TerminalPanel title="Reports">
        <div className="wc-actions" style={{ marginTop: 0, marginBottom: '0.75rem' }}>
          <Link className="wc-option" to="/reports/regional/new">
            <span className="wc-option-key">[+]</span> COMPILE NEW REPORT
          </Link>
        </div>
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} /> : null}
        {data && reports.length === 0 ? <EmptyState message="No regional reports compiled yet." /> : null}
        {reports.length > 0 ? (
          <DataTable<RegionalReportSummary>
            rowKey={(report) => report.id}
            columns={[
              {
                key: 'id',
                header: 'Report',
                render: (report) => <Link to={`/reports/regional/${report.id}`}>#{report.id}</Link>,
              },
              {
                key: 'station',
                header: 'Source station',
                render: (report) => (
                  <Link to={`/stations/${report.sourceStationId}`}>#{report.sourceStationId}</Link>
                ),
              },
              { key: 'region', header: 'Region', render: (report) => report.region },
              { key: 'created', header: 'Compiled', render: (report) => formatUtc(report.createdAt) },
            ]}
            rows={reports}
          />
        ) : null}
      </TerminalPanel>
    </>
  );
}
