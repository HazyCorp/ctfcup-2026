import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import { localDateTimeToUtcIso, formatUtc } from '../../format';
import type { TelemetrySample } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataTable from '../../components/data/DataTable';
import UtcDateTimeField from '../../components/forms/UtcDateTimeField';
import NumericField from '../../components/forms/NumericField';
import TerminalButton from '../../components/forms/TerminalButton';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import Sparkline from './Sparkline';
import { timeFilterSchema, type TimeFilterValues } from './telemetrySchema';

export default function ChipTelemetryPage() {
  const { chipId } = useParams();
  const id = Number(chipId);
  const { api } = useAuth();
  const [filter, setFilter] = useState<{ from: string | null; to: string | null; limit: number }>({
    from: null,
    to: null,
    limit: 100,
  });
  const { data, loading, error } = useApiData(
    () => api.telemetryHistory(id, filter),
    [api, id, filter],
  );

  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<TimeFilterValues>({
    resolver: zodResolver(timeFilterSchema),
    defaultValues: { from: '', to: '', limit: '100' },
  });

  const applyFilter = handleSubmit((values) => {
    setFilter({
      from: values.from ? localDateTimeToUtcIso(values.from) : null,
      to: values.to ? localDateTimeToUtcIso(values.to) : null,
      limit: values.limit.trim() === '' ? 100 : Number.parseInt(values.limit.trim(), 10),
    });
  });

  const samples = data?.samples ?? [];
  const turbiditySeries = [...samples].reverse().map((sample) => sample.turbidity);

  return (
    <>
      <DialogHeader
        title="Telemetry history"
        subtitle={`Sensor readings recorded for chip #${id}.`}
      />
      <TerminalPanel title="Time filter">
        <form onSubmit={applyFilter} noValidate>
          <div className="wc-filters">
            <UtcDateTimeField label="From (local)" error={errors.from?.message} {...register('from')} />
            <UtcDateTimeField label="To (local)" error={errors.to?.message} {...register('to')} />
            <NumericField
              label="Limit"
              integer
              hint="1–100"
              error={errors.limit?.message}
              {...register('limit')}
            />
            <TerminalButton type="submit" small>
              Apply
            </TerminalButton>
          </div>
        </form>
      </TerminalPanel>

      <TerminalPanel title="Readings">
        {loading ? <LoadingState /> : null}
        {error ? <ErrorTranscript error={error} /> : null}
        {data && samples.length === 0 ? (
          <EmptyState message="No telemetry samples match the filter." />
        ) : null}
        {samples.length > 1 ? (
          <div style={{ marginBottom: '0.75rem' }}>
            <span className="wc-label">Turbidity trend (oldest → newest)</span>
            <Sparkline values={turbiditySeries} label="Turbidity trend" />
          </div>
        ) : null}
        {samples.length > 0 ? (
          <DataTable<TelemetrySample>
            rowKey={(sample) => sample.id}
            columns={[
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
        <div className="wc-actions">
          <Link className="wc-option" to={`/chips/${id}`}>
            <span className="wc-option-key">[←]</span> BACK TO CHIP RECORD
          </Link>
        </div>
      </TerminalPanel>
    </>
  );
}
