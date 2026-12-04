import { request } from './client';
import type {
  AuthResponse,
  ChipMaintenance,
  ChipSummary,
  ChipTechnical,
  DiagnosticReport,
  DiagnosticRunResponse,
  Firmware,
  HealthResponse,
  Incident,
  Operator,
  Station,
  StationCard,
} from './types';

export type ChipView = 'summary' | 'technical' | 'maintenance';

interface TokenSource {
  token: string | null;
}

export function createApi(session: TokenSource) {
  const token = () => session.token;

  return {
    health: () => request<HealthResponse>('/health'),

    register: (callsign: string, password: string) =>
      request<AuthResponse>('/api/operators/register', {
        method: 'POST',
        body: { callsign, password },
      }),

    login: (callsign: string, password: string) =>
      request<AuthResponse>('/api/operators/login', {
        method: 'POST',
        body: { callsign, password },
      }),

    logout: () =>
      request<void>('/api/operators/logout', { method: 'POST', token: token() }),

    me: () => request<Operator>('/api/operators/me', { token: token() }),

    listStations: () => request<Station[]>('/api/stations', { token: token() }),

    getStation: (stationId: number) =>
      request<StationCard>(`/api/stations/${stationId}`, { token: token() }),

    createStation: (body: {
      name: string;
      region: string;
      intakeType: string;
      reservoirCapacityLiters: number;
    }) => request<Station>('/api/stations', { method: 'POST', body, token: token() }),

    patchStation: (
      stationId: number,
      body: Partial<{ name: string; region: string; reservoirCapacityLiters: number }>,
    ) =>
      request<Station>(`/api/stations/${stationId}`, { method: 'PATCH', body, token: token() }),

    listFirmware: (filter: { model?: string; mode?: string } = {}) => {
      const params = new URLSearchParams();
      if (filter.model) params.set('model', filter.model);
      if (filter.mode) params.set('mode', filter.mode);
      const query = params.toString();
      return request<Firmware[]>(`/api/firmware${query ? `?${query}` : ''}`, { token: token() });
    },

    getFirmware: (firmwareId: number) =>
      request<Firmware>(`/api/firmware/${firmwareId}`, { token: token() }),

    listChips: () => request<ChipSummary[]>('/api/chips', { token: token() }),

    createChip: (body: {
      model: string;
      settlement: string;
      purificationMode: string;
      recoveryKey: string;
    }) => request<ChipMaintenance>('/api/chips', { method: 'POST', body, token: token() }),

    chipView: (chipId: number, view: ChipView) =>
      request<ChipSummary | ChipTechnical | ChipMaintenance>(
        `/api/chips/${chipId}?view=${view}`,
        { token: token() },
      ),

    chipSummary: (chipId: number) =>
      request<ChipSummary>(`/api/chips/${chipId}?view=summary`, { token: token() }),

    chipTechnical: (chipId: number) =>
      request<ChipTechnical>(`/api/chips/${chipId}?view=technical`, { token: token() }),

    chipMaintenance: (chipId: number) =>
      request<ChipMaintenance>(`/api/chips/${chipId}?view=maintenance`, { token: token() }),

    patchChip: (chipId: number, body: { settlement?: string; purificationMode?: string }) =>
      request<ChipTechnical>(`/api/chips/${chipId}`, { method: 'PATCH', body, token: token() }),

    assignFirmware: (chipId: number, firmwareId: number) =>
      request<ChipTechnical>(`/api/chips/${chipId}/firmware`, {
        method: 'POST',
        body: { firmwareId },
        token: token(),
      }),

    installChip: (chipId: number, stationId: number) =>
      request<ChipTechnical>(`/api/chips/${chipId}/install`, {
        method: 'POST',
        body: { stationId },
        token: token(),
      }),

    activateChip: (chipId: number) =>
      request<ChipTechnical>(`/api/chips/${chipId}/activate`, { method: 'POST', token: token() }),

    chipToMaintenance: (chipId: number) =>
      request<ChipTechnical>(`/api/chips/${chipId}/maintenance`, { method: 'POST', token: token() }),

    decommissionChip: (chipId: number) =>
      request<ChipTechnical>(`/api/chips/${chipId}/decommission`, {
        method: 'POST',
        token: token(),
      }),

    runDiagnostic: (
      chipId: number,
      body: { ph: number; turbidity: number; radiation: number; temperature: number },
    ) =>
      request<DiagnosticRunResponse>(`/api/chips/${chipId}/diagnostics`, {
        method: 'POST',
        body,
        token: token(),
      }),

    diagnosticHistory: (chipId: number) =>
      request<DiagnosticReport[]>(`/api/chips/${chipId}/diagnostics`, { token: token() }),

    diagnosticReport: (reportId: number) =>
      request<DiagnosticReport>(`/api/diagnostics/${reportId}`, { token: token() }),

    listIncidents: (status?: string) =>
      request<Incident[]>(`/api/incidents${status ? `?status=${encodeURIComponent(status)}` : ''}`, {
        token: token(),
      }),

    acknowledgeIncident: (incidentId: number, comment?: string) =>
      request<Incident>(`/api/incidents/${incidentId}/acknowledge`, {
        method: 'POST',
        body: comment ? { comment } : {},
        token: token(),
      }),

    resolveIncident: (incidentId: number, comment?: string) =>
      request<Incident>(`/api/incidents/${incidentId}/resolve`, {
        method: 'POST',
        body: comment ? { comment } : {},
        token: token(),
      }),
  };
}

export type Api = ReturnType<typeof createApi>;
