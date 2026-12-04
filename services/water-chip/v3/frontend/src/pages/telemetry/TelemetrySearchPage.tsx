import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { ApiError } from '../../api/client';
import { formatUtc, localDateTimeToUtcIso } from '../../format';
import type { TelemetrySample } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import TerminalInput from '../../components/forms/TerminalInput';
import UtcDateTimeField from '../../components/forms/UtcDateTimeField';
import NumericField from '../../components/forms/NumericField';
import TerminalButton from '../../components/forms/TerminalButton';
import DataTable from '../../components/data/DataTable';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';

export default function TelemetrySearchPage() {
  const { api } = useAuth();
  const [q, setQ] = useState('');
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [limit, setLimit] = useState('100');
  const [samples, setSamples] = useState<TelemetrySample[] | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const abortRef = useRef<AbortController | null>(null);

  useEffect(() => () => abortRef.current?.abort(), []);

  const runSearch = () => {
    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;
    setLoading(true);
    setError(null);
    const limitValue = limit.trim() === '' ? 100 : Number.parseInt(limit.trim(), 10);
    api
      .searchTelemetry(
        q,
        {
          from: from ? localDateTimeToUtcIso(from) : null,
          to: to ? localDateTimeToUtcIso(to) : null,
          limit: Number.isFinite(limitValue) ? Math.min(100, Math.max(1, limitValue)) : 100,
        },
        controller.signal,
      )
      .then((result) => {
        if (!controller.signal.aborted) {
          setSamples(result.samples);
          setLoading(false);
        }
      })
      .catch((err: unknown) => {
        if (!controller.signal.aborted) {
          setError(err);
          setLoading(false);
        }
      });
  };

  const qTrimmed = q.trim();
  const qError = qTrimmed.length === 0 ? 'Search query is required' : qTrimmed.length > 200 ? 'Query must be at most 200 characters' : null;

  return (
    <>
      <DialogHeader
        title="Telemetry search"
        subtitle="Search comments across your own sensor readings."
      />
      <TerminalPanel title="Search criteria">
        <form
          noValidate
          onSubmit={(event) => {
            event.preventDefault();
            if (!qError) runSearch();
          }}
        >
          <div className="wc-filters">
            <TerminalInput
              label="Query"
              hint="1–200 characters, matched against comments"
              value={q}
              onChange={(event) => setQ(event.target.value)}
              required
            />
            <UtcDateTimeField label="From (local)" value={from} onChange={(event) => setFrom(event.target.value)} />
            <UtcDateTimeField label="To (local)" value={to} onChange={(event) => setTo(event.target.value)} />
            <NumericField label="Limit" integer value={limit} onChange={(event) => setLimit(event.target.value)} />
            <TerminalButton type="submit" small disabled={loading}>
              {loading ? 'Searching…' : 'Search'}
            </TerminalButton>
          </div>
          {qError && q !== '' ? <div className="wc-field-error">{qError}</div> : null}
        </form>
      </TerminalPanel>

      <TerminalPanel title="Results">
        {loading ? <LoadingState label="Searching telemetry" /> : null}
        {error ? (
          error instanceof ApiError && error.code === 'NETWORK_ERROR' ? null : (
            <ErrorTranscript error={error} />
          )
        ) : null}
        {samples === null && !loading ? (
          <EmptyState message="Run a search to see matching readings." />
        ) : null}
        {samples !== null && samples.length === 0 && !loading ? (
          <EmptyState message="No readings match the query." />
        ) : null}
        {samples !== null && samples.length > 0 ? (
          <DataTable<TelemetrySample>
            rowKey={(sample) => sample.id}
            columns={[
              {
                key: 'chip',
                header: 'Chip',
                render: (s) => <Link to={`/chips/${s.chipId}`}>#{s.chipId}</Link>,
              },
              { key: 'measured', header: 'Measured', render: (s) => formatUtc(s.measuredAt) },
              { key: 'ph', header: 'pH', render: (s) => s.ph },
              { key: 'turbidity', header: 'Turbidity', render: (s) => s.turbidity },
              { key: 'radiation', header: 'Radiation', render: (s) => s.radiation },
              { key: 'temperature', header: 'Temperature', render: (s) => s.temperature },
              { key: 'comment', header: 'Comment', render: (s) => s.comment },
            ]}
            rows={samples}
          />
        ) : null}
      </TerminalPanel>
    </>
  );
}
