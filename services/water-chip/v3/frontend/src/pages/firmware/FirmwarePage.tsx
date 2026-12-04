import { useState } from 'react';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import { CHIP_MODELS, PURIFICATION_MODES, type Firmware } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import TerminalSelect from '../../components/forms/TerminalSelect';
import DataTable from '../../components/data/DataTable';
import EntityStatus from '../../components/data/EntityStatus';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';

export default function FirmwarePage() {
  const { api } = useAuth();
  const [model, setModel] = useState('');
  const [mode, setMode] = useState('');
  const { data, loading, error } = useApiData<Firmware[]>(
    () => api.listFirmware({ model: model || undefined, mode: mode || undefined }),
    [api, model, mode],
  );

  return (
    <>
      <DialogHeader
        title="Firmware registry"
        subtitle="Purification firmware images available for installation."
      />
      <TerminalPanel title="Filters">
        <div className="wc-filters">
          <TerminalSelect
            label="Compatible model"
            options={CHIP_MODELS.map((m) => ({ value: m, label: m }))}
            placeholder="All models"
            value={model}
            onChange={(event) => setModel(event.target.value)}
          />
          <TerminalSelect
            label="Purification mode"
            options={PURIFICATION_MODES.map((m) => ({ value: m, label: m }))}
            placeholder="All modes"
            value={mode}
            onChange={(event) => setMode(event.target.value)}
          />
        </div>
      </TerminalPanel>
      <TerminalPanel title="Firmware images">
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} /> : null}
        {data && data.length === 0 ? <EmptyState message="No firmware matches the filters." /> : null}
        {data && data.length > 0 ? (
          <DataTable<Firmware>
            rowKey={(fw) => fw.id}
            columns={[
              { key: 'version', header: 'Version', render: (fw) => fw.version },
              { key: 'model', header: 'Model', render: (fw) => fw.compatibleModel },
              {
                key: 'modes',
                header: 'Supported modes',
                render: (fw) => fw.supportedModes.join(', '),
              },
              {
                key: 'deprecated',
                header: 'Status',
                render: (fw) => <EntityStatus status={fw.deprecated ? 'DEPRECATED' : 'SUPPORTED'} />,
              },
              { key: 'notes', header: 'Release notes', render: (fw) => fw.releaseNotes },
            ]}
            rows={data}
          />
        ) : null}
      </TerminalPanel>
    </>
  );
}
