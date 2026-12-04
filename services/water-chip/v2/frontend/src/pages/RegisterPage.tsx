import { useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../auth/AuthContext';
import TerminalInput from '../components/forms/TerminalInput';
import TerminalPassword from '../components/forms/TerminalPassword';
import TerminalButton from '../components/forms/TerminalButton';
import TerminalPanel from '../components/layout/TerminalPanel';
import ErrorTranscript from '../components/feedback/ErrorTranscript';

const registerSchema = z
  .object({
    callsign: z
      .string()
      .regex(/^[A-Za-z0-9_]{3,32}$/, 'Callsign must be 3–32 characters of [A-Za-z0-9_]'),
    password: z.string().min(8, 'Password must be at least 8 characters').max(128, 'Password must be at most 128 characters'),
    passwordConfirm: z.string(),
  })
  .refine((values) => values.password === values.passwordConfirm, {
    path: ['passwordConfirm'],
    message: 'Passwords do not match',
  });

type RegisterValues = z.infer<typeof registerSchema>;

export default function RegisterPage() {
  const { api, setSession } = useAuth();
  const navigate = useNavigate();
  const [serverError, setServerError] = useState<unknown>(null);
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<RegisterValues>({ resolver: zodResolver(registerSchema) });

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    try {
      const response = await api.register(values.callsign, values.password);
      setSession(response.token, response.operator);
      navigate('/', { replace: true });
    } catch (error) {
      setServerError(error);
    }
  });

  return (
    <div className="wc-auth">
      <div className="wc-brand">
        WATERCHIP
        <small>STATION INTELLIGENCE</small>
      </div>
      <TerminalPanel title="Register operator">
        <p className="wc-muted">The station issues credentials to new settlement operators.</p>
        <form onSubmit={onSubmit} noValidate>
          <TerminalInput
            label="Callsign"
            autoComplete="username"
            hint="3–32 characters: letters, digits, underscore"
            error={errors.callsign?.message}
            required
            {...register('callsign')}
          />
          <TerminalPassword
            label="Password"
            autoComplete="new-password"
            hint="8–128 characters"
            error={errors.password?.message}
            required
            {...register('password')}
          />
          <TerminalPassword
            label="Confirm password"
            autoComplete="new-password"
            error={errors.passwordConfirm?.message}
            required
            {...register('passwordConfirm')}
          />
          <ErrorTranscript error={serverError} title="REGISTRATION REFUSED" />
          <div className="wc-actions">
            <TerminalButton variant="primary" type="submit" disabled={isSubmitting}>
              {isSubmitting ? 'Registering…' : 'Register operator'}
            </TerminalButton>
          </div>
        </form>
        <p className="wc-faint" style={{ marginTop: '1rem' }}>
          Already registered? <Link to="/login">Establish uplink</Link>.
        </p>
      </TerminalPanel>
    </div>
  );
}
