import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../../auth/AuthContext';
import { fileToBase64, MAX_CLASS_FILE_BYTES } from '../../api/base64';
import DialogHeader from '../../components/layout/DialogHeader';
import TerminalPanel from '../../components/layout/TerminalPanel';
import TerminalInput from '../../components/forms/TerminalInput';
import TerminalButton from '../../components/forms/TerminalButton';
import FileUploadField from '../../components/forms/FileUploadField';
import ErrorTranscript from '../../components/feedback/ErrorTranscript';

export const profileSchema = z.object({
  name: z.string().min(1, 'Name is required').max(80, 'Name must be at most 80 characters'),
  className: z
    .string()
    .min(1, 'Class name is required')
    .max(255, 'Class name must be at most 255 characters')
    .regex(
      /^[A-Za-z0-9_$]+(\.[A-Za-z0-9_$]+)*$/,
      'Class name must be a binary name like PurgeProfile or example.PurgeProfile',
    ),
});

export type ProfileFormValues = z.infer<typeof profileSchema>;

export default function CalibrationProfileNewPage() {
  const { api } = useAuth();
  const navigate = useNavigate();
  const [file, setFile] = useState<File | null>(null);
  const [fileError, setFileError] = useState<string | null>(null);
  const [serverError, setServerError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<ProfileFormValues>({ resolver: zodResolver(profileSchema) });

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    setFileError(null);
    if (!file) {
      setFileError('Select a compiled .class file');
      return;
    }
    setBusy(true);
    try {
      const bytecode = await fileToBase64(file);
      const profile = await api.createCalibrationProfile({
        name: values.name,
        className: values.className,
        bytecode,
      });
      navigate(`/calibration-profiles/${profile.id}`);
    } catch (error) {
      setServerError(error);
    } finally {
      setBusy(false);
    }
  });

  return (
    <>
      <DialogHeader
        title="Upload calibration profile"
        subtitle="Register a compiled purification rule class with the station."
      />
      <TerminalPanel title="Profile record">
        <form onSubmit={onSubmit} noValidate>
          <TerminalInput
            label="Profile name"
            error={errors.name?.message}
            required
            maxLength={80}
            {...register('name')}
          />
          <TerminalInput
            label="Class name"
            hint="Binary class name, e.g. PurgeProfile or example.PurgeProfile"
            error={errors.className?.message}
            required
            maxLength={255}
            {...register('className')}
          />
          <FileUploadField
            label="Class file"
            accept=".class"
            maxBytes={MAX_CLASS_FILE_BYTES}
            required
            error={fileError ?? undefined}
            onFileSelected={setFile}
          />
          <p className="wc-faint">
            The class is transferred as Base64 and evaluated by the station telemetry worker.
            The UI never executes uploaded code.
          </p>
          <ErrorTranscript error={serverError} title="UPLOAD REFUSED" />
          <div className="wc-actions">
            <TerminalButton variant="primary" type="submit" disabled={busy}>
              {busy ? 'Uploading…' : 'Upload profile'}
            </TerminalButton>
            <TerminalButton onClick={() => navigate(-1)} disabled={busy}>
              Cancel
            </TerminalButton>
          </div>
        </form>
      </TerminalPanel>
    </>
  );
}
