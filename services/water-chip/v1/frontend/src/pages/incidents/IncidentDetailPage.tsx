import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../../auth/AuthContext';
import { ApiError } from '../../api/client';
import type { Incident } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataList from '../../components/data/DataList';
import EntityStatus from '../../components/data/EntityStatus';
import TerminalTextarea from '../../components/forms/TerminalTextarea';
import TerminalButton from '../../components/forms/TerminalButton';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import SuccessTranscript from '../../components/feedback/SuccessTranscript';
import { formatUtc } from '../../format';

const commentSchema = z.object({
  comment: z.string().max(512, 'Comment must be at most 512 characters'),
});

type CommentValues = z.infer<typeof commentSchema>;

export default function IncidentDetailPage() {
  const { incidentId } = useParams();
  const id = Number(incidentId);
  const { api } = useAuth();
  const [incident, setIncident] = useState<Incident | null>(null);
  const [notFound, setNotFound] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);

  // Incident list is the only read path; locate this incident in it.
  useEffect(() => {
    let cancelled = false;
    api
      .listIncidents()
      .then((list) => {
        if (cancelled) return;
        const found = list.find((item) => item.id === id) ?? null;
        setIncident(found);
        if (!found) {
          setNotFound(new ApiError(404, 'INCIDENT_NOT_FOUND', 'Incident was not found'));
        }
        setLoading(false);
      })
      .catch((err: unknown) => {
        if (cancelled) return;
        setNotFound(err);
        setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [api, id]);

  const [actionError, setActionError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<CommentValues>({ resolver: zodResolver(commentSchema), defaultValues: { comment: '' } });

  const act = (kind: 'acknowledge' | 'resolve', values: CommentValues) => {
    setBusy(kind);
    setActionError(null);
    setSuccess(null);
    const comment = values.comment.trim() === '' ? undefined : values.comment;
    const call =
      kind === 'acknowledge' ? api.acknowledgeIncident(id, comment) : api.resolveIncident(id, comment);
    call
      .then((updated) => {
        setIncident(updated);
        setSuccess(kind === 'acknowledge' ? 'Incident acknowledged.' : 'Incident resolved.');
      })
      .catch((err: unknown) => setActionError(err))
      .finally(() => setBusy(null));
  };

  const canAcknowledge = incident?.status === 'OPEN';
  const canResolve = incident?.status === 'OPEN' || incident?.status === 'ACKNOWLEDGED';

  return (
    <>
      <DialogHeader
        title={incident ? `Incident #${incident.id}` : 'Incident record'}
        subtitle={incident ? `${incident.type} — raised ${formatUtc(incident.createdAt)}` : undefined}
      />
      {loading ? <LoadingState /> : null}
      {notFound ? <ErrorTranscript error={notFound} title="INCIDENT UNAVAILABLE" /> : null}
      {incident ? (
        <>
          <TerminalPanel title="Incident data">
            <DataList
              items={[
                { label: 'Type', value: incident.type },
                { label: 'Status', value: <EntityStatus status={incident.status} /> },
                { label: 'Chip', value: <Link to={`/chips/${incident.chipId}`}>#{incident.chipId}</Link> },
                {
                  label: 'Report',
                  value:
                    incident.reportId !== null ? (
                      <Link to={`/diagnostics/${incident.reportId}`}>#{incident.reportId}</Link>
                    ) : (
                      '—'
                    ),
                },
                { label: 'Raised', value: formatUtc(incident.createdAt) },
                { label: 'Updated', value: formatUtc(incident.updatedAt) },
                { label: 'Resolved', value: incident.resolvedAt ? formatUtc(incident.resolvedAt) : '—' },
              ]}
            />
            {incident.comment ? (
              <>
                <h3 className="wc-panel-title" style={{ marginTop: '1rem' }}>
                  Operator comment
                </h3>
                <div className="wc-mono-block">{incident.comment}</div>
              </>
            ) : null}
          </TerminalPanel>

          {incident.status !== 'RESOLVED' ? (
            <TerminalPanel title="Incident actions">
              <form noValidate>
                <TerminalTextarea
                  label="Comment"
                  hint="Optional, up to 512 characters."
                  error={errors.comment?.message}
                  maxLength={512}
                  {...register('comment')}
                />
                <div className="wc-actions">
                  <TerminalButton
                    disabled={!canAcknowledge || busy !== null}
                    onClick={handleSubmit((values) => act('acknowledge', values))}
                  >
                    {busy === 'acknowledge' ? 'Working…' : 'Acknowledge'}
                  </TerminalButton>
                  <TerminalButton
                    variant="primary"
                    disabled={!canResolve || busy !== null}
                    onClick={handleSubmit((values) => act('resolve', values))}
                  >
                    {busy === 'resolve' ? 'Working…' : 'Resolve'}
                  </TerminalButton>
                </div>
              </form>
            </TerminalPanel>
          ) : (
            <TerminalPanel title="Incident actions">
              <p className="wc-muted">Incident is resolved. No further actions available.</p>
            </TerminalPanel>
          )}
          <ErrorTranscript error={actionError} title="ACTION REFUSED" />
          <SuccessTranscript message={success} />
        </>
      ) : null}
    </>
  );
}
