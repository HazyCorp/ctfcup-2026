import { useState } from 'react';
import { useNavigate, useParams } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import { ApiError } from '../../api/client';
import type { CalibrationProfile, CalibrationReport } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataList from '../../components/data/DataList';
import DataTable from '../../components/data/DataTable';
import TerminalInput from '../../components/forms/TerminalInput';
import TerminalButton from '../../components/forms/TerminalButton';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import SuccessTranscript from '../../components/feedback/SuccessTranscript';
import ConfirmDialog from '../../components/feedback/ConfirmDialog';
import { formatUtc } from '../../format';

const evaluateSchema = z.object({
  chipSerial: z
    .string()
    .min(1, 'Chip serial is required')
    .max(32, 'Chip serial must be at most 32 characters'),
});

type EvaluateValues = z.infer<typeof evaluateSchema>;

export default function CalibrationProfileDetailPage() {
  const { profileId } = useParams();
  const id = Number(profileId);
  const { api } = useAuth();
  const navigate = useNavigate();
  const profile = useApiData<CalibrationProfile>(() => api.getCalibrationProfile(id), [api, id]);
  const reports = useApiData<{ reports: CalibrationReport[] }>(
    () => api.calibrationProfileReports(id),
    [api, id],
  );
  const ownChips = useApiData(() => api.listChips(), [api]);

  const [serverError, setServerError] = useState<unknown>(null);
  const [result, setResult] = useState<CalibrationReport | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [deleteBusy, setDeleteBusy] = useState(false);
  const [deleteError, setDeleteError] = useState<unknown>(null);

  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<EvaluateValues>({ resolver: zodResolver(evaluateSchema) });

  const onEvaluate = handleSubmit(async (values) => {
    setServerError(null);
    setResult(null);
    try {
      const report = await api.evaluateCalibrationProfile(id, values.chipSerial);
      setResult(report);
      reports.reload();
    } catch (error) {
      setServerError(error);
    }
  });

  const onDelete = async () => {
    setConfirmDelete(false);
    setDeleteBusy(true);
    setDeleteError(null);
    try {
      await api.deleteCalibrationProfile(id);
      navigate('/calibration-profiles');
    } catch (error) {
      setDeleteError(error);
    } finally {
      setDeleteBusy(false);
    }
  };

  const profileGone =
    profile.error instanceof ApiError && profile.error.status === 404;

  return (
    <>
      <DialogHeader
        title={profile.data ? `Profile ${profile.data.name}` : 'Calibration profile'}
        subtitle={profile.data ? `Class ${profile.data.className}` : undefined}
      />
      {profile.loading ? <LoadingState /> : null}
      {profileGone ? (
        <TerminalPanel title="Profile record">
          <ErrorTranscript error={profile.error} title="PROFILE NOT FOUND" />
          <p className="wc-muted">
            The profile was deleted or never existed. Calibration reports were removed with it.
          </p>
        </TerminalPanel>
      ) : null}
      {profile.error && !profileGone ? (
        <ErrorTranscript error={profile.error} title="PROFILE UNAVAILABLE" />
      ) : null}

      {profile.data ? (
        <>
          <TerminalPanel title="Profile record">
            <DataList
              items={[
                { label: 'Name', value: profile.data.name },
                { label: 'Class', value: profile.data.className },
                { label: 'Uploaded', value: formatUtc(profile.data.createdAt) },
              ]}
            />
            <div className="wc-actions">
              <TerminalButton
                variant="danger"
                disabled={deleteBusy}
                onClick={() => setConfirmDelete(true)}
              >
                {deleteBusy ? 'Deleting…' : 'Delete profile'}
              </TerminalButton>
            </div>
            <ErrorTranscript error={deleteError} title="DELETE REFUSED" />
          </TerminalPanel>

          <TerminalPanel title="Evaluate chip">
            <p className="wc-muted">
              Enter any known chip serial. Federated diagnostics permits evaluating chips
              outside your own inventory.
            </p>
            <form onSubmit={onEvaluate} noValidate>
              <TerminalInput
                label="Chip serial"
                hint="Free-form serial, e.g. WC-001042. Your own serials are suggested, not required."
                error={errors.chipSerial?.message}
                required
                maxLength={32}
                list="wc-known-serials"
                autoComplete="off"
                {...register('chipSerial')}
              />
              <datalist id="wc-known-serials">
                {(ownChips.data ?? []).map((chip) => (
                  <option key={chip.id} value={chip.serial} />
                ))}
              </datalist>
              <ErrorTranscript error={serverError} title="EVALUATION REFUSED" />
              <div className="wc-actions">
                <TerminalButton variant="primary" type="submit" disabled={isSubmitting}>
                  {isSubmitting ? 'Evaluating…' : 'Run profile'}
                </TerminalButton>
              </div>
            </form>
            {result ? (
              <>
                <SuccessTranscript
                  message={`Report #${result.id} recorded for ${result.chipSerial}.`}
                />
                <DataList
                  items={[
                    { label: 'Chip serial', value: result.chipSerial },
                    { label: 'Status', value: result.status },
                    { label: 'Diagnostic', value: result.diagnostic },
                    { label: 'Recorded', value: formatUtc(result.createdAt) },
                  ]}
                />
              </>
            ) : null}
          </TerminalPanel>

          <TerminalPanel title="Calibration reports">
            {reports.loading ? <LoadingState /> : null}
            {reports.error ? <ErrorTranscript error={reports.error} /> : null}
            {reports.data && reports.data.reports.length === 0 ? (
              <EmptyState message="No reports recorded for this profile." />
            ) : null}
            {reports.data && reports.data.reports.length > 0 ? (
              <DataTable<CalibrationReport>
                rowKey={(report) => report.id}
                columns={[
                  { key: 'id', header: 'Report', render: (report) => `#${report.id}` },
                  { key: 'serial', header: 'Chip serial', render: (report) => report.chipSerial },
                  { key: 'status', header: 'Status', render: (report) => report.status },
                  { key: 'diagnostic', header: 'Diagnostic', render: (report) => report.diagnostic },
                  {
                    key: 'created',
                    header: 'Recorded',
                    render: (report) => formatUtc(report.createdAt),
                  },
                ]}
                rows={reports.data.reports}
              />
            ) : null}
          </TerminalPanel>
        </>
      ) : null}

      <ConfirmDialog
        open={confirmDelete}
        title="Delete calibration profile"
        message={`Profile ${profile.data?.name ?? ''} and all its calibration reports will be permanently deleted.`}
        confirmLabel="Delete profile"
        busy={deleteBusy}
        onCancel={() => setConfirmDelete(false)}
        onConfirm={() => void onDelete()}
      />
    </>
  );
}
