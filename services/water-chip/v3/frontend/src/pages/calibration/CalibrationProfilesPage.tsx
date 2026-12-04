import { Link } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type { CalibrationProfile } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataTable from '../../components/data/DataTable';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import { formatUtc } from '../../format';

export default function CalibrationProfilesPage() {
  const { api } = useAuth();
  const { data, loading, error } = useApiData(() => api.listCalibrationProfiles(), [api]);

  return (
    <>
      <DialogHeader
        title="Calibration profiles"
        subtitle="Uploaded purification rule classes registered under your callsign."
      />
      <TerminalPanel title="Profiles">
        <div className="wc-actions" style={{ marginTop: 0, marginBottom: '0.75rem' }}>
          <Link className="wc-option" to="/calibration-profiles/new">
            <span className="wc-option-key">[+]</span> UPLOAD NEW PROFILE
          </Link>
        </div>
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} /> : null}
        {data && data.length === 0 ? <EmptyState message="No calibration profiles uploaded." /> : null}
        {data && data.length > 0 ? (
          <DataTable<CalibrationProfile>
            rowKey={(profile) => profile.id}
            columns={[
              {
                key: 'name',
                header: 'Name',
                render: (profile) => (
                  <Link to={`/calibration-profiles/${profile.id}`}>{profile.name}</Link>
                ),
              },
              { key: 'class', header: 'Class', render: (profile) => profile.className },
              { key: 'created', header: 'Uploaded', render: (profile) => formatUtc(profile.createdAt) },
            ]}
            rows={data}
          />
        ) : null}
      </TerminalPanel>
    </>
  );
}
