import { Link, useParams } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type { DiagnosticReport } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataList from '../../components/data/DataList';
import EntityStatus from '../../components/data/EntityStatus';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import { formatUtc } from '../../format';

export default function DiagnosticReportPage() {
  const { reportId } = useParams();
  const id = Number(reportId);
  const { api } = useAuth();
  const { data, loading, error } = useApiData<DiagnosticReport>(
    () => api.diagnosticReport(id),
    [api, id],
  );

  return (
    <>
      <DialogHeader
        title={data ? `Diagnostic report #${data.id}` : 'Diagnostic report'}
        subtitle={data ? `Recorded ${formatUtc(data.createdAt)}` : undefined}
      />
      {loading ? <LoadingState /> : null}
      {error ? <ErrorTranscript error={error} title="REPORT UNAVAILABLE" /> : null}
      {data ? (
        <TerminalPanel title="Report data">
          <DataList
            items={[
              { label: 'Chip', value: <Link to={`/chips/${data.chipId}`}>#{data.chipId}</Link> },
              { label: 'pH', value: data.ph },
              { label: 'Turbidity', value: data.turbidity },
              { label: 'Radiation', value: data.radiation },
              { label: 'Temperature', value: data.temperature },
              { label: 'Quality index', value: data.qualityIndex },
              { label: 'Filter wear', value: `${data.filterWearPercent}%` },
              { label: 'Status', value: <EntityStatus status={data.status} /> },
              { label: 'Failure risk', value: <EntityStatus status={data.failureRisk} /> },
              { label: 'Recommended mode', value: data.recommendedMode },
              { label: 'Recorded', value: formatUtc(data.createdAt) },
            ]}
          />
          <h3 className="wc-panel-title" style={{ marginTop: '1rem' }}>
            Diagnostic transcript
          </h3>
          <div className="wc-mono-block">{data.diagnostic}</div>
        </TerminalPanel>
      ) : null}
    </>
  );
}
