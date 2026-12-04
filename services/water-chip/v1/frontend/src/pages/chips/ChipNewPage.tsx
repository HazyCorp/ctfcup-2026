import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../../auth/AuthContext';
import { CHIP_MODELS, PURIFICATION_MODES } from '../../api/types';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import TerminalInput from '../../components/forms/TerminalInput';
import TerminalSelect from '../../components/forms/TerminalSelect';
import TerminalPassword from '../../components/forms/TerminalPassword';
import TerminalButton from '../../components/forms/TerminalButton';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';

const chipSchema = z.object({
  model: z.enum(CHIP_MODELS),
  settlement: z.string().min(1, 'Settlement is required').max(80, 'Settlement must be at most 80 characters'),
  purificationMode: z.enum(PURIFICATION_MODES),
  recoveryKey: z
    .string()
    .min(1, 'Recovery key is required')
    .max(256, 'Recovery key must be at most 256 characters'),
});

type ChipValues = z.infer<typeof chipSchema>;

export default function ChipNewPage() {
  const { api } = useAuth();
  const navigate = useNavigate();
  const [serverError, setServerError] = useState<unknown>(null);
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<ChipValues>({
    resolver: zodResolver(chipSchema),
    defaultValues: { model: 'AQUAPUR_13', purificationMode: 'CHARCOAL' },
  });

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    try {
      const chip = await api.createChip(values);
      navigate(`/chips/${chip.id}`);
    } catch (error) {
      setServerError(error);
    }
  });

  return (
    <>
      <DialogHeader title="Register chip" subtitle="Enroll a new water chip in the warehouse." />
      <TerminalPanel title="Chip record">
        <form onSubmit={onSubmit} noValidate>
          <TerminalSelect
            label="Model"
            options={CHIP_MODELS.map((m) => ({ value: m, label: m }))}
            error={errors.model?.message}
            required
            {...register('model')}
          />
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
          <TerminalPassword
            label="Recovery key"
            hint="Private emergency key, 1–256 characters. Stored by the station; never shown in lists."
            error={errors.recoveryKey?.message}
            required
            maxLength={256}
            autoComplete="off"
            {...register('recoveryKey')}
          />
          <ErrorTranscript error={serverError} title="REGISTRATION REFUSED" />
          <div className="wc-actions">
            <TerminalButton variant="primary" type="submit" disabled={isSubmitting}>
              {isSubmitting ? 'Registering…' : 'Register chip'}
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
