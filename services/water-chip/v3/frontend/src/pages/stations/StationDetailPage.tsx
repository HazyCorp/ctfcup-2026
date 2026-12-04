import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../../auth/AuthContext';
import { useApiData } from '../../hooks/useApiData';
import type { StationCard } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import DataList from '../../components/data/DataList';
import DataTable from '../../components/data/DataTable';
import EntityStatus from '../../components/data/EntityStatus';
import TerminalInput from '../../components/forms/TerminalInput';
import TerminalTextarea from '../../components/forms/TerminalTextarea';
import NumericField from '../../components/forms/NumericField';
import TerminalButton from '../../components/forms/TerminalButton';
import EmptyState from '../../components/feedback/EmptyState';
import LoadingState from '../../components/feedback/LoadingState';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';
import SuccessTranscript from '../../components/feedback/SuccessTranscript';
import { formatUtc } from '../../format';

const editSchema = z.object({
  name: z.string().min(1, 'Name is required').max(80, 'Name must be at most 80 characters'),
  region: z.string().min(1, 'Region is required').max(512, 'Region must be at most 512 characters'),
  reservoirCapacityLiters: z
    .string()
    .min(1, 'Capacity is required')
    .refine((value) => /^-?\d+$/.test(value.trim()), 'Capacity must be an integer')
    .transform((value) => Number.parseInt(value.trim(), 10))
    .pipe(z.number().int().min(1).max(1_000_000_000)),
});

type EditValues = z.input<typeof editSchema>;
type EditOutput = z.output<typeof editSchema>;

export default function StationDetailPage() {
  const { stationId } = useParams();
  const id = Number(stationId);
  const { api, operator } = useAuth();
  const { data, loading, error, reload } = useApiData<StationCard>(
    () => api.getStation(id),
    [api, id],
  );

  return (
    <>
      <DialogHeader
        title={data ? data.name : 'Station record'}
        subtitle={data ? `Region: ${data.region}\nRegistered ${formatUtc(data.createdAt)}` : undefined}
      />
      {loading ? <LoadingState /> : null}
      {error ? <ErrorTranscript error={error} title="STATION RECORD UNAVAILABLE" /> : null}
      {data ? (
        <>
          <TerminalPanel title="Station data">
            <DataList
              items={[
                { label: 'Station ID', value: data.id },
                { label: 'Name', value: data.name },
                { label: 'Region', value: data.region },
                { label: 'Intake type', value: data.intakeType },
                { label: 'Reservoir capacity', value: `${data.reservoirCapacityLiters.toLocaleString()} L` },
                { label: 'Operator', value: data.owner.callsign },
                { label: 'Registered', value: formatUtc(data.createdAt) },
              ]}
            />
          </TerminalPanel>

          <TerminalPanel title="Installed chips">
            {data.chips.length === 0 ? (
              <EmptyState message="No chips installed at this station." />
            ) : (
              <DataTable
                rowKey={(chip) => chip.id}
                columns={[
                  {
                    key: 'serial',
                    header: 'Serial',
                    render: (chip) => <Link to={`/chips/${chip.id}`}>{chip.serial}</Link>,
                  },
                  { key: 'model', header: 'Model', render: (chip) => chip.model },
                  {
                    key: 'status',
                    header: 'Status',
                    render: (chip) => <EntityStatus status={chip.status} />,
                  },
                ]}
                rows={data.chips}
              />
            )}
          </TerminalPanel>

          {data.owner.id === operator?.id ? (
            <StationEditForm station={data} onSaved={reload} />
          ) : null}
        </>
      ) : null}
    </>
  );
}

function StationEditForm({ station, onSaved }: { station: StationCard; onSaved: () => void }) {
  const { api } = useAuth();
  const [serverError, setServerError] = useState<unknown>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isSubmitting },
  } = useForm<EditValues, unknown, EditOutput>({ resolver: zodResolver(editSchema) });

  useEffect(() => {
    reset({
      name: station.name,
      region: station.region,
      reservoirCapacityLiters: String(station.reservoirCapacityLiters),
    });
  }, [station, reset]);

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    setSuccess(null);
    try {
      await api.patchStation(station.id, values);
      setSuccess('Station record updated.');
      onSaved();
    } catch (err) {
      setServerError(err);
    }
  });

  return (
    <TerminalPanel title="Edit station record">
      <form onSubmit={onSubmit} noValidate>
        <TerminalInput label="Name" error={errors.name?.message} required {...register('name')} />
        <TerminalTextarea
          label="Region"
          error={errors.region?.message}
          required
          {...register('region')}
        />
        <NumericField
          label="Reservoir capacity (liters)"
          integer
          error={errors.reservoirCapacityLiters?.message}
          required
          {...register('reservoirCapacityLiters')}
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
