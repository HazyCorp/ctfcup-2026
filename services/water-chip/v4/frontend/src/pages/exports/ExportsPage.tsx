import { Link } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type { ExportEntry, ExportList } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataTable from '../../components/data/DataTable';
import DownloadField from '../../components/forms/DownloadField';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import { formatUtc } from '../../format';

export default function ExportsPage() {
  const { api } = useAuth();
  const { data, loading, error } = useApiData<ExportList>(() => api.listExports(), [api]);
  const entries = data?.exports ?? [];

  return (
    <>
      <DialogHeader
        title="Diagnostic exports"
        subtitle="Registration logs generated for your water chips."
      />
      <TerminalPanel title="Your exports">
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} /> : null}
        {data && entries.length === 0 ? <EmptyState message="No exports recorded yet." /> : null}
        {entries.length > 0 ? (
          <DataTable<ExportEntry>
            rowKey={(entry) => entry.name}
            columns={[
              { key: 'name', header: 'Name', render: (entry) => entry.name },
              { key: 'serial', header: 'Chip serial', render: (entry) => entry.chipSerial },
              { key: 'size', header: 'Size (bytes)', render: (entry) => entry.size },
              { key: 'created', header: 'Recorded', render: (entry) => formatUtc(entry.createdAt) },
            ]}
            rows={entries}
          />
        ) : null}
      </TerminalPanel>
      <TerminalPanel title="Download export">
        <DownloadField defaultName={entries.length > 0 ? entries[0].name : ''} />
        <p className="wc-faint">
          Per-chip exports are also available from each{' '}
          <Link to="/chips">chip record</Link>.
        </p>
      </TerminalPanel>
    </>
  );
}
