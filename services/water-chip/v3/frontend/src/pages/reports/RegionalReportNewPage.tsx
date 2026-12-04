import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import TerminalSelect from '../../components/forms/TerminalSelect';
import TerminalButton from '../../components/forms/TerminalButton';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';

export default function RegionalReportNewPage() {
  const { api, operator } = useAuth();
  const navigate = useNavigate();
  const stations = useApiData(() => api.listStations(), [api]);
  const [stationId, setStationId] = useState('');
  const [serverError, setServerError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  const ownStations = (stations.data ?? []).filter((station) => station.owner.id === operator?.id);

  const submit = async () => {
    setBusy(true);
    setServerError(null);
    try {
      const report = await api.createRegionalReport(Number(stationId));
      navigate(`/reports/regional/${report.id}`);
    } catch (error) {
      setServerError(error);
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      <DialogHeader
        title="Compile regional report"
        subtitle="Aggregate telemetry from all your stations in the selected region."
      />
      <TerminalPanel title="Source station">
        {stations.loading ? <LoadingState /> : null}
        {stations.error ? <ErrorTranscript error={stations.error} /> : null}
        {stations.data && ownStations.length === 0 ? (
          <EmptyState message="You need your own station before compiling a regional report." />
        ) : null}
        {ownStations.length > 0 ? (
          <form
            noValidate
            onSubmit={(event) => {
              event.preventDefault();
              if (stationId !== '') void submit();
            }}
          >
            <TerminalSelect
              label="Station"
              options={ownStations.map((station) => ({
                value: String(station.id),
                label: `${station.name} — ${station.region}`,
              }))}
              placeholder="Select one of your stations"
              value={stationId}
              onChange={(event) => setStationId(event.target.value)}
              required
            />
            <ErrorTranscript error={serverError} title="COMPILATION REFUSED" />
            <div className="wc-actions">
              <TerminalButton variant="primary" type="submit" disabled={stationId === '' || busy}>
                {busy ? 'Compiling…' : 'Compile report'}
              </TerminalButton>
            </div>
          </form>
        ) : null}
      </TerminalPanel>
    </>
  );
}
