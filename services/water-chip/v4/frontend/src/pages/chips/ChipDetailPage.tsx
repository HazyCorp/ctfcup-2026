import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type {
  ChipMaintenance,
  ChipSummary,
  ChipTechnical,
  DiagnosticReport,
  Firmware,
  Station,
} from '../../api/types';
import { PURIFICATION_MODES } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataList from '../../components/data/DataList';
import DataTable from '../../components/data/DataTable';
import EntityStatus from '../../components/data/EntityStatus';
import ReadOnlyField from '../../components/forms/ReadOnlyField';
import TerminalSelect from '../../components/forms/TerminalSelect';
import TerminalInput from '../../components/forms/TerminalInput';
import NumericField from '../../components/forms/NumericField';
import TerminalButton from '../../components/forms/TerminalButton';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import SuccessTranscript from '../../components/feedback/SuccessTranscript';
import ConfirmDialog from '../../components/feedback/ConfirmDialog';
import { formatNumber, formatUtc } from '../../format';
import type { ChipStatusResponse } from '../../api/types';
import UtcDateTimeField from '../../components/forms/UtcDateTimeField';
import TerminalTextarea from '../../components/forms/TerminalTextarea';
import { telemetrySchema, toUtcIso, type TelemetryFormValues, type TelemetryOutput } from '../telemetry/telemetrySchema';

type ViewKey = 'summary' | 'technical' | 'maintenance';

export default function ChipDetailPage() {
  const { chipId } = useParams();
  const id = Number(chipId);
  const { api, operator } = useAuth();
  const summary = useApiData<ChipSummary>(() => api.chipSummary(id), [api, id]);
  const [view, setView] = useState<ViewKey>('summary');

  const isOwner = summary.data?.owner.id === operator?.id;

  return (
    <>
      <DialogHeader
        title={summary.data ? `Chip ${summary.data.serial}` : 'Chip record'}
        subtitle={
          summary.data
            ? `Chip ${summary.data.serial} is registered to ${summary.data.owner.callsign}.\nCurrent condition: ${summary.data.status}`
            : undefined
        }
      />
      {summary.loading ? <LoadingState /> : null}
      {summary.error ? <ErrorTranscript error={summary.error} title="CHIP RECORD UNAVAILABLE" /> : null}
      {summary.data ? (
        <>
          <TerminalPanel title="View selector">
            <div className="wc-options" role="tablist" aria-label="Chip views">
              {(
                [
                  ['summary', '[1] VIEW SUMMARY'],
                  ['technical', '[2] VIEW TECHNICAL RECORD'],
                  ['maintenance', '[3] ENTER MAINTENANCE MODE'],
                ] as [ViewKey, string][]
              ).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  role="tab"
                  aria-selected={view === key}
                  className={`wc-option${view === key ? ' wc-option-active' : ''}`}
                  onClick={() => setView(key)}
                >
                  {label}
                </button>
              ))}
            </div>
          </TerminalPanel>

          {view === 'summary' ? <ChipSummaryView chip={summary.data} /> : null}
          {view === 'technical' ? <ChipTechnicalView chipId={id} /> : null}
          {view === 'maintenance' ? <ChipMaintenanceView chipId={id} /> : null}

          {isOwner ? (
            <>
              <ChipStatusPanel chipId={id} />
              <ChipActions chip={summary.data} onChanged={summary.reload} />
              <ChipEditForm chipId={id} onSaved={summary.reload} />
              <TelemetrySection chip={summary.data} />
              <DiagnosticsSection chip={summary.data} />
              <TerminalPanel title="Diagnostic exports">
                <Link className="wc-option" to={`/chips/${id}/exports`}>
                  <span className="wc-option-key">[E]</span> VIEW CHIP EXPORTS
                </Link>
              </TerminalPanel>
            </>
          ) : null}
        </>
      ) : null}
    </>
  );
}

function ChipSummaryView({ chip }: { chip: ChipSummary }) {
  return (
    <TerminalPanel title="Summary">
      <DataList
        items={[
          { label: 'Serial', value: chip.serial },
          { label: 'Model', value: chip.model },
          { label: 'Status', value: <EntityStatus status={chip.status} /> },
          {
            label: 'Station',
            value:
              chip.stationId !== null ? <Link to={`/stations/${chip.stationId}`}>#{chip.stationId}</Link> : '—',
          },
          { label: 'Operator', value: chip.owner.callsign },
        ]}
      />
    </TerminalPanel>
  );
}

function technicalItems(chip: ChipTechnical) {
  return [
    { label: 'Serial', value: chip.serial },
    { label: 'Model', value: chip.model },
    { label: 'Status', value: <EntityStatus status={chip.status} /> },
    {
      label: 'Station',
      value: chip.stationId !== null ? <Link to={`/stations/${chip.stationId}`}>#{chip.stationId}</Link> : '—',
    },
    { label: 'Operator', value: chip.owner.callsign },
    { label: 'Settlement', value: chip.settlement },
    { label: 'Purification mode', value: chip.purificationMode },
    {
      label: 'Firmware',
      value: chip.firmware ? `${chip.firmware.version} (${chip.firmware.compatibleModel})` : 'not assigned',
    },
    { label: 'Last diagnostic', value: chip.lastDiagnosticStatus ?? '—' },
    { label: 'Last quality index', value: formatNumber(chip.lastQualityIndex) },
    { label: 'Registered', value: formatUtc(chip.createdAt) },
    { label: 'Updated', value: formatUtc(chip.updatedAt) },
  ];
}

function ChipTechnicalView({ chipId }: { chipId: number }) {
  const { api } = useAuth();
  const { data, loading, error } = useApiData<ChipTechnical>(
    () => api.chipTechnical(chipId),
    [api, chipId],
  );
  return (
    <TerminalPanel title="Technical record">
      {loading ? <LoadingState /> : null}
      {error ? <ErrorTranscript error={error} /> : null}
      {data ? <DataList items={technicalItems(data)} /> : null}
    </TerminalPanel>
  );
}

function ChipMaintenanceView({ chipId }: { chipId: number }) {
  const { api } = useAuth();
  const { data, loading, error } = useApiData<ChipMaintenance>(
    () => api.chipMaintenance(chipId),
    [api, chipId],
  );
  const [revealed, setRevealed] = useState(false);

  useEffect(() => {
    setRevealed(false);
  }, [chipId]);

  return (
    <TerminalPanel title="Maintenance record">
      {loading ? <LoadingState /> : null}
      {error ? <ErrorTranscript error={error} /> : null}
      {data ? (
        <>
          <DataList items={technicalItems(data)} />
          <ReadOnlyField
            label="Recovery key"
            value={revealed ? data.recoveryKey : '••••••••••••••••'}
            secret
          />
          <div className="wc-actions">
            <TerminalButton small onClick={() => setRevealed((value) => !value)} aria-pressed={revealed}>
              {revealed ? 'Conceal recovery key' : 'Reveal recovery key'}
            </TerminalButton>
          </div>
        </>
      ) : null}
    </TerminalPanel>
  );
}

function ChipActions({ chip, onChanged }: { chip: ChipSummary; onChanged: () => void }) {
  const { api, operator } = useAuth();
  const [busy, setBusy] = useState<string | null>(null);
  const [actionError, setActionError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [confirmDecommission, setConfirmDecommission] = useState(false);
  const [firmwareId, setFirmwareId] = useState('');
  const [stationId, setStationId] = useState('');

  const firmware = useApiData<Firmware[]>(() => api.listFirmware(), [api]);
  const stations = useApiData<Station[]>(() => api.listStations(), [api]);
  const ownStations = (stations.data ?? []).filter((station) => station.owner.id === operator?.id);
  const compatibleFirmware = (firmware.data ?? []).filter((fw) => fw.compatibleModel === chip.model);

  const run = async (label: string, action: () => Promise<unknown>, done: string) => {
    setBusy(label);
    setActionError(null);
    setSuccess(null);
    try {
      await action();
      setSuccess(done);
      onChanged();
    } catch (err) {
      setActionError(err);
    } finally {
      setBusy(null);
    }
  };

  const canAssignFirmware = ['WAREHOUSE', 'INSTALLED', 'MAINTENANCE'].includes(chip.status);
  const canInstall = chip.status === 'WAREHOUSE';
  const canActivate = ['INSTALLED', 'MAINTENANCE'].includes(chip.status);
  const canMaintenance = chip.status === 'ACTIVE';
  const canDecommission = chip.status !== 'DECOMMISSIONED';

  return (
    <TerminalPanel title="Chip operations">
      <div className="wc-filters">
        <TerminalSelect
          label="Firmware image"
          options={compatibleFirmware.map((fw) => ({
            value: String(fw.id),
            label: `${fw.version} — ${fw.supportedModes.join(', ')}`,
          }))}
          placeholder="Select firmware"
          value={firmwareId}
          onChange={(event) => setFirmwareId(event.target.value)}
        />
        <TerminalButton
          small
          disabled={!canAssignFirmware || firmwareId === '' || busy !== null}
          onClick={() =>
            void run('firmware', () => api.assignFirmware(chip.id, Number(firmwareId)), 'Firmware assigned.')
          }
        >
          Assign firmware
        </TerminalButton>
      </div>
      <div className="wc-filters">
        <TerminalSelect
          label="Your station"
          options={ownStations.map((station) => ({ value: String(station.id), label: station.name }))}
          placeholder="Select station"
          value={stationId}
          onChange={(event) => setStationId(event.target.value)}
        />
        <TerminalButton
          small
          disabled={!canInstall || stationId === '' || busy !== null}
          onClick={() =>
            void run('install', () => api.installChip(chip.id, Number(stationId)), 'Chip installed.')
          }
        >
          Install
        </TerminalButton>
      </div>
      <div className="wc-actions">
        <TerminalButton
          disabled={!canActivate || busy !== null}
          onClick={() => void run('activate', () => api.activateChip(chip.id), 'Chip activated.')}
        >
          {busy === 'activate' ? 'Working…' : 'Activate'}
        </TerminalButton>
        <TerminalButton
          disabled={!canMaintenance || busy !== null}
          onClick={() =>
            void run('maintenance', () => api.chipToMaintenance(chip.id), 'Chip moved to maintenance.')
          }
        >
          {busy === 'maintenance' ? 'Working…' : 'Maintenance mode'}
        </TerminalButton>
        <TerminalButton
          variant="danger"
          disabled={!canDecommission || busy !== null}
          onClick={() => setConfirmDecommission(true)}
        >
          Decommission
        </TerminalButton>
      </div>
      <ErrorTranscript error={actionError} title="OPERATION REFUSED" />
      <SuccessTranscript message={success} />
      <ConfirmDialog
        open={confirmDecommission}
        title="Decommission chip"
        message={`Chip ${chip.serial} will be permanently decommissioned. This cannot be undone.`}
        confirmLabel="Decommission"
        busy={busy === 'decommission'}
        onCancel={() => setConfirmDecommission(false)}
        onConfirm={() => {
          setConfirmDecommission(false);
          void run('decommission', () => api.decommissionChip(chip.id), 'Chip decommissioned.');
        }}
      />
    </TerminalPanel>
  );
}

const editSchema = z.object({
  settlement: z.string().min(1, 'Settlement is required').max(80, 'Settlement must be at most 80 characters'),
  purificationMode: z.enum(PURIFICATION_MODES),
});

type EditValues = z.infer<typeof editSchema>;

function ChipEditForm({ chipId, onSaved }: { chipId: number; onSaved: () => void }) {
  const { api } = useAuth();
  const technical = useApiData<ChipTechnical>(() => api.chipTechnical(chipId), [api, chipId]);
  const [serverError, setServerError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isSubmitting },
  } = useForm<EditValues>({ resolver: zodResolver(editSchema) });

  useEffect(() => {
    if (technical.data) {
      reset({ settlement: technical.data.settlement, purificationMode: technical.data.purificationMode as never });
    }
  }, [technical.data, reset]);

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    setSuccess(null);
    try {
      await api.patchChip(chipId, values);
      setSuccess('Chip record updated.');
      onSaved();
    } catch (err) {
      setServerError(err);
    }
  });

  return (
    <TerminalPanel title="Edit chip record">
      <form onSubmit={onSubmit} noValidate>
        <TerminalInput
          label="Settlement"
          error={errors.settlement?.message}
          required
          maxLength={80}
          {...register('settlement')}
        />
        <TerminalSelect
          label="Purification mode"
          options={PURIFICATION_MODES.map((m) => ({ value: m, label: m }))}
          error={errors.purificationMode?.message}
          required
          {...register('purificationMode')}
        />
        <ErrorTranscript error={serverError} title="UPDATE REFUSED" />
        <SuccessTranscript message={success} />
        <div className="wc-actions">
          <TerminalButton variant="primary" type="submit" disabled={isSubmitting}>
            {isSubmitting ? 'Saving…' : 'Save changes'}
          </TerminalButton>
        </div>
      </form>
    </TerminalPanel>
  );
}

const readingSchema = z.object({
  ph: numericField(0, 14, 'pH'),
  turbidity: numericField(0, 100, 'Turbidity'),
  radiation: numericField(0, 10, 'Radiation'),
  temperature: numericField(-50, 100, 'Temperature'),
});

function numericField(min: number, max: number, label: string) {
  return z
    .string()
    .min(1, `${label} is required`)
    .refine((value) => Number.isFinite(Number(value.trim())), `${label} must be a number`)
    .transform((value) => Number(value.trim()))
    .pipe(z.number().min(min, `${label} must be at least ${min}`).max(max, `${label} must be at most ${max}`));
}

export type ReadingValues = z.input<typeof readingSchema>;
export type ReadingOutput = z.output<typeof readingSchema>;
export { readingSchema };

function DiagnosticsSection({ chip }: { chip: ChipSummary }) {
  const { api } = useAuth();
  const history = useApiData<DiagnosticReport[]>(() => api.diagnosticHistory(chip.id), [api, chip.id]);
  const [serverError, setServerError] = useState<unknown>(null);
  const [result, setResult] = useState<string | null>(null);
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<ReadingValues, unknown, ReadingOutput>({ resolver: zodResolver(readingSchema) });

  const canRun = chip.status === 'ACTIVE' || chip.status === 'MAINTENANCE';

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    setResult(null);
    try {
      const response = await api.runDiagnostic(chip.id, values);
      setResult(
        response.incident
          ? `Report #${response.report.id} recorded (${response.report.status}). Incident #${response.incident.id} opened: ${response.incident.type}.`
          : `Report #${response.report.id} recorded (${response.report.status}). No incident raised.`,
      );
      history.reload();
    } catch (err) {
      setServerError(err);
    }
  });

  return (
    <>
      <TerminalPanel title="Run diagnostics">
        {!canRun ? (
          <p className="wc-muted">Diagnostics is available while the chip is ACTIVE or in MAINTENANCE.</p>
        ) : null}
        <form onSubmit={onSubmit} noValidate>
          <div className="wc-grid-2">
            <NumericField label="pH" error={errors.ph?.message} required {...register('ph')} />
            <NumericField
              label="Turbidity"
              error={errors.turbidity?.message}
              required
              {...register('turbidity')}
            />
            <NumericField
              label="Radiation"
              error={errors.radiation?.message}
              required
              {...register('radiation')}
            />
            <NumericField
              label="Temperature"
              error={errors.temperature?.message}
              required
              {...register('temperature')}
            />
          </div>
          <ErrorTranscript error={serverError} title="DIAGNOSTICS REFUSED" />
          <SuccessTranscript message={result} />
          <div className="wc-actions">
            <TerminalButton variant="primary" type="submit" disabled={!canRun || isSubmitting}>
              {isSubmitting ? 'Analyzing…' : 'Run diagnostics'}
            </TerminalButton>
          </div>
        </form>
      </TerminalPanel>

      <TerminalPanel title="Diagnostic history">
        {history.loading ? <LoadingState /> : null}
        {history.error ? <ErrorTranscript error={history.error} /> : null}
        {history.data && history.data.length === 0 ? (
          <EmptyState message="No diagnostic reports recorded for this chip." />
        ) : null}
        {history.data && history.data.length > 0 ? (
          <DataTable<DiagnosticReport>
            rowKey={(report) => report.id}
            columns={[
              {
                key: 'id',
                header: 'Report',
                render: (report) => <Link to={`/diagnostics/${report.id}`}>#{report.id}</Link>,
              },
              {
                key: 'status',
                header: 'Status',
                render: (report) => <EntityStatus status={report.status} />,
              },
              { key: 'quality', header: 'Quality', render: (report) => report.qualityIndex },
              { key: 'wear', header: 'Filter wear %', render: (report) => report.filterWearPercent },
              { key: 'risk', header: 'Risk', render: (report) => <EntityStatus status={report.failureRisk} /> },
              { key: 'created', header: 'Recorded', render: (report) => formatUtc(report.createdAt) },
            ]}
            rows={history.data}
          />
        ) : null}
      </TerminalPanel>
    </>
  );
}

function ChipStatusPanel({ chipId }: { chipId: number }) {
  const { api } = useAuth();
  const { data, loading, error } = useApiData<ChipStatusResponse>(
    () => api.chipStatus(chipId),
    [api, chipId],
  );

  return (
    <TerminalPanel title="Chip status">
      {loading ? <LoadingState /> : null}
      {error ? <ErrorTranscript error={error} /> : null}
      {data ? (
        <>
          <DataList
            items={[
              { label: 'Chip status', value: <EntityStatus status={data.chipStatus} /> },
              { label: 'Open incidents', value: data.openIncidents },
            ]}
          />
          {data.latestSample === null ? (
            <EmptyState message="No telemetry samples yet. Submit a reading to evaluate the chip." />
          ) : (
            <>
              <h3 className="wc-panel-title" style={{ marginTop: '1rem' }}>
                Latest sample
              </h3>
              <DataList
                items={[
                  { label: 'Measured', value: formatUtc(data.latestSample.measuredAt) },
                  { label: 'pH', value: data.latestSample.ph },
                  { label: 'Turbidity', value: data.latestSample.turbidity },
                  { label: 'Radiation', value: data.latestSample.radiation },
                  { label: 'Temperature', value: data.latestSample.temperature },
                  { label: 'Comment', value: data.latestSample.comment },
                ]}
              />
            </>
          )}
          {data.evaluation ? (
            <>
              <h3 className="wc-panel-title" style={{ marginTop: '1rem' }}>
                Evaluation
              </h3>
              <DataList
                items={[
                  { label: 'Quality index', value: data.evaluation.qualityIndex },
                  { label: 'Filter wear', value: `${data.evaluation.filterWearPercent}%` },
                  { label: 'Status', value: <EntityStatus status={data.evaluation.status} /> },
                  { label: 'Failure risk', value: <EntityStatus status={data.evaluation.failureRisk} /> },
                  { label: 'Recommended mode', value: data.evaluation.recommendedMode },
                ]}
              />
            </>
          ) : null}
        </>
      ) : null}
    </TerminalPanel>
  );
}

function TelemetrySection({ chip }: { chip: ChipSummary }) {
  const { api } = useAuth();
  const [serverError, setServerError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isSubmitting },
  } = useForm<TelemetryFormValues, unknown, TelemetryOutput>({ resolver: zodResolver(telemetrySchema) });

  const canSubmit = ['INSTALLED', 'ACTIVE', 'MAINTENANCE'].includes(chip.status);

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    setSuccess(null);
    try {
      const sample = await api.submitTelemetry(chip.id, {
        ph: values.ph,
        turbidity: values.turbidity,
        radiation: values.radiation,
        temperature: values.temperature,
        comment: values.comment,
        measuredAt: toUtcIso(values.measuredAt),
      });
      setSuccess(`Reading #${sample.id} recorded.`);
      reset();
    } catch (err) {
      setServerError(err);
    }
  });

  return (
    <TerminalPanel title="Submit sensor reading">
      {!canSubmit ? (
        <p className="wc-muted">
          Telemetry is accepted while the chip is INSTALLED, ACTIVE or in MAINTENANCE.
        </p>
      ) : null}
      <form onSubmit={onSubmit} noValidate>
        <div className="wc-grid-2">
          <NumericField label="pH" error={errors.ph?.message} required {...register('ph')} />
          <NumericField
            label="Turbidity"
            error={errors.turbidity?.message}
            required
            {...register('turbidity')}
          />
          <NumericField
            label="Radiation"
            error={errors.radiation?.message}
            required
            {...register('radiation')}
          />
          <NumericField
            label="Temperature"
            error={errors.temperature?.message}
            required
            {...register('temperature')}
          />
        </div>
        <TerminalTextarea
          label="Comment"
          hint="1–512 characters."
          error={errors.comment?.message}
          required
          maxLength={512}
          {...register('comment')}
        />
        <UtcDateTimeField
          label="Measured at (local time)"
          hint="Converted to UTC before submission."
          error={errors.measuredAt?.message}
          required
          {...register('measuredAt')}
        />
        <ErrorTranscript error={serverError} title="TELEMETRY REFUSED" />
        <SuccessTranscript message={success} />
        <div className="wc-actions">
          <TerminalButton variant="primary" type="submit" disabled={!canSubmit || isSubmitting}>
            {isSubmitting ? 'Recording…' : 'Record reading'}
          </TerminalButton>
          <Link className="wc-option" to={`/chips/${chip.id}/telemetry`}>
            <span className="wc-option-key">[T]</span> OPEN TELEMETRY HISTORY
          </Link>
        </div>
      </form>
    </TerminalPanel>
  );
}
