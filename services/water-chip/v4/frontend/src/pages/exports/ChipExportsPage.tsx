import { Link, useParams } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type { ChipSummary, ExportEntry, ExportList } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataTable from '../../components/data/DataTable';
import DownloadField from '../../components/forms/DownloadField';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import { formatUtc } from '../../format';

export default function ChipExportsPage() {
  const { chipId } = useParams();
  const id = Number(chipId);
  const { api } = useAuth();
  const chip = useApiData<ChipSummary>(() => api.chipSummary(id), [api, id]);
  const { data, loading, error } = useApiData<ExportList>(() => api.listChipExports(id), [api, id]);
  const entries = data?.exports ?? [];

  const defaultName = chip.data ? `${chip.data.serial}.log` : '';

  return (
    <>
      <DialogHeader
        title={chip.data ? `Exports of ${chip.data.serial}` : 'Chip exports'}
        subtitle={chip.data ? `Diagnostic files registered for chip ${chip.data.serial}.` : undefined}
      />
      <TerminalPanel title="Export registry">
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} title="EXPORTS UNAVAILABLE" /> : null}
        {data && entries.length === 0 ? <EmptyState message="No exports recorded for this chip." /> : null}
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
      {chip.data ? (
        <TerminalPanel title="Download export">
          <DownloadField defaultName={defaultName} />
        </TerminalPanel>
      ) : null}
      <div className="wc-actions">
        <Link className="wc-option" to={`/chips/${id}`}>
          <span className="wc-option-key">[←]</span> BACK TO CHIP RECORD
        </Link>
      </div>
    </>
  );
}
