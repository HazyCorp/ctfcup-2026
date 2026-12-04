import { useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { zodResolver } from '@hookform/resolvers/zod';
import { useAuth } from '../auth/AuthContext';
import TerminalInput from '../components/forms/TerminalInput';
import TerminalPassword from '../components/forms/TerminalPassword';
import TerminalButton from '../components/forms/TerminalButton';
import TerminalPanel from '../components/layout/TerminalPanel';
import ErrorTranscript from '../components/feedback/ErrorTranscript';

const loginSchema = z.object({
  callsign: z.string().min(1, 'Callsign is required'),
  password: z.string().min(1, 'Password is required'),
});

type LoginValues = z.infer<typeof loginSchema>;

export default function LoginPage() {
  const { api, setSession } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [serverError, setServerError] = useState<unknown>(null);
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<LoginValues>({ resolver: zodResolver(loginSchema) });

  const onSubmit = handleSubmit(async (values) => {
    setServerError(null);
    try {
      const response = await api.login(values.callsign, values.password);
      setSession(response.token, response.operator);
      const from = (location.state as { from?: string } | null)?.from ?? '/';
      navigate(from, { replace: true });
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
      <TerminalPanel title="Operator uplink">
        <p className="wc-muted">Identify yourself to the station intelligence.</p>
        <form onSubmit={onSubmit} noValidate>
          <TerminalInput
            label="Callsign"
            autoComplete="username"
            error={errors.callsign?.message}
            required
            {...register('callsign')}
          />
          <TerminalPassword
            label="Password"
            autoComplete="current-password"
            error={errors.password?.message}
            required
            {...register('password')}
          />
          <ErrorTranscript error={serverError} title="UPLINK REFUSED" />
          <div className="wc-actions">
            <TerminalButton variant="primary" type="submit" disabled={isSubmitting}>
              {isSubmitting ? 'Connecting…' : 'Establish uplink'}
            </TerminalButton>
          </div>
        </form>
        <p className="wc-faint" style={{ marginTop: '1rem' }}>
          No station credentials yet? <Link to="/register">Register an operator</Link>.
        </p>
      </TerminalPanel>
    </div>
  );
}
