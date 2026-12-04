import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../../auth/AuthContext';
import { INTAKE_TYPES } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import TerminalInput from '../../components/forms/TerminalInput';
import TerminalTextarea from '../../components/forms/TerminalTextarea';
import TerminalRadioGroup from '../../components/forms/TerminalRadioGroup';
import NumericField from '../../components/forms/NumericField';
import TerminalButton from '../../components/forms/TerminalButton';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';

export const stationSchema = z.object({
  name: z.string().min(1, 'Name is required').max(80, 'Name must be at most 80 characters'),
  region: z.string().min(1, 'Region is required').max(512, 'Region must be at most 512 characters'),
  intakeType: z.enum(INTAKE_TYPES),
  reservoirCapacityLiters: z
    .string()
    .min(1, 'Capacity is required')
    .refine((value) => /^-?\d+$/.test(value.trim()), 'Capacity must be an integer')
    .transform((value) => Number.parseInt(value.trim(), 10))
    .pipe(z.number().int().min(1, 'Capacity must be at least 1').max(1_000_000_000, 'Capacity must be at most 1000000000')),
});

export type StationFormValues = z.input<typeof stationSchema>;
export type StationFormOutput = z.output<typeof stationSchema>;

export default function StationNewPage() {
  const { api } = useAuth();
  const navigate = useNavigate();
  const [serverError, setServerError] = useState<unknown>(null);
  const {
    register,
    handleSubmit,
    watch,
    setValue,
    formState: { errors, isSubmitting },
  } = useForm<StationFormValues, unknown, StationFormOutput>({
    resolver: zodResolver(stationSchema),
    defaultValues: { intakeType: 'GROUNDWATER' },
  });

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    try {
      const station = await api.createStation(values);
      navigate(`/stations/${station.id}`);
    } catch (error) {
      setServerError(error);
    }
  });

  return (
    <>
      <DialogHeader title="Register station" subtitle="New water purification station enrollment." />
      <TerminalPanel title="Station record">
        <form onSubmit={onSubmit} noValidate>
          <TerminalInput
            label="Station name"
            error={errors.name?.message}
            required
            maxLength={80}
            {...register('name')}
          />
          <TerminalTextarea
            label="Region"
            hint="Up to 512 characters. Stored verbatim."
            error={errors.region?.message}
            required
            maxLength={512}
            {...register('region')}
          />
          <TerminalRadioGroup
            label="Intake type"
            name="intakeType"
            options={INTAKE_TYPES.map((type) => ({ value: type, label: type }))}
            value={watch('intakeType')}
            onChange={(value) => setValue('intakeType', value as StationFormValues['intakeType'], { shouldValidate: true })}
            error={errors.intakeType?.message}
          />
          <NumericField
            label="Reservoir capacity (liters)"
            integer
            error={errors.reservoirCapacityLiters?.message}
            required
            {...register('reservoirCapacityLiters')}
          />
          <ErrorTranscript error={serverError} title="REGISTRATION REFUSED" />
          <div className="wc-actions">
            <TerminalButton variant="primary" type="submit" disabled={isSubmitting}>
              {isSubmitting ? 'Registering…' : 'Register station'}
            </TerminalButton>
            <TerminalButton onClick={() => navigate(-1)} disabled={isSubmitting}>
              Cancel
            </TerminalButton>
          </div>
        </form>
      </TerminalPanel>
    </>
  );
}
