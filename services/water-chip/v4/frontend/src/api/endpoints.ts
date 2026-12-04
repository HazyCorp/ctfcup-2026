import { request, requestDownload, type DownloadResult } from './client';
import type {
  AuthResponse,
  CalibrationProfile,
  CalibrationReport,
  ChipMaintenance,
  ChipStatusResponse,
  ChipSummary,
  ChipTechnical,
  DiagnosticReport,
  DiagnosticRunResponse,
  ExportList,
  Firmware,
  HealthResponse,
  Incident,
  Operator,
  RegionalReportFull,
  RegionalReportSummary,
  Station,
  StationCard,
  TelemetrySample,
  TelemetrySamplesResponse,
} from './types';

export interface TimeFilter {
  from?: string | null;
  to?: string | null;
  limit?: number;
}

function timeQuery(filter: TimeFilter): string {
  const params = new URLSearchParams();
  if (filter.from) params.set('from', filter.from);
  if (filter.to) params.set('to', filter.to);
  if (filter.limit !== undefined) params.set('limit', String(filter.limit));
  const query = params.toString();
  return query ? `?${query}` : '';
}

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

    submitTelemetry: (
      chipId: number,
      body: {
        ph: number;
        turbidity: number;
        radiation: number;
        temperature: number;
        comment: string;
        measuredAt: string;
      },
    ) =>
      request<TelemetrySample>(`/api/chips/${chipId}/telemetry`, {
        method: 'POST',
        body,
        token: token(),
      }),

    telemetryHistory: (chipId: number, filter: TimeFilter = {}, signal?: AbortSignal) =>
      request<TelemetrySamplesResponse>(`/api/chips/${chipId}/telemetry${timeQuery(filter)}`, {
        token: token(),
        signal,
      }),

    chipStatus: (chipId: number) =>
      request<ChipStatusResponse>(`/api/chips/${chipId}/status`, { token: token() }),

    searchTelemetry: (
      query: string,
      filter: TimeFilter = {},
      signal?: AbortSignal,
    ) => {
      const params = new URLSearchParams();
      params.set('q', query);
      if (filter.from) params.set('from', filter.from);
      if (filter.to) params.set('to', filter.to);
      if (filter.limit !== undefined) params.set('limit', String(filter.limit));
      return request<TelemetrySamplesResponse>(`/api/telemetry/search?${params.toString()}`, {
        token: token(),
        signal,
      });
    },

    createRegionalReport: (stationId: number) =>
      request<RegionalReportFull>('/api/reports/regional', {
        method: 'POST',
        body: { stationId },
        token: token(),
      }),

    listRegionalReports: () =>
      request<{ reports: RegionalReportSummary[] }>('/api/reports/regional', { token: token() }),

    getRegionalReport: (reportId: number) =>
      request<RegionalReportFull>(`/api/reports/regional/${reportId}`, { token: token() }),

    createCalibrationProfile: (body: { name: string; className: string; bytecode: string }) =>
      request<CalibrationProfile>('/api/calibration-profiles', {
        method: 'POST',
        body,
        token: token(),
      }),

    listCalibrationProfiles: () =>
      request<CalibrationProfile[]>('/api/calibration-profiles', { token: token() }),

    getCalibrationProfile: (profileId: number) =>
      request<CalibrationProfile>(`/api/calibration-profiles/${profileId}`, { token: token() }),

    deleteCalibrationProfile: (profileId: number) =>
      request<void>(`/api/calibration-profiles/${profileId}`, {
        method: 'DELETE',
        token: token(),
      }),

    evaluateCalibrationProfile: (profileId: number, chipSerial: string) =>
      request<CalibrationReport>(`/api/calibration-profiles/${profileId}/evaluate`, {
        method: 'POST',
        body: { chipSerial },
        token: token(),
      }),

    calibrationProfileReports: (profileId: number) =>
      request<{ reports: CalibrationReport[] }>(
        `/api/calibration-profiles/${profileId}/reports`,
        { token: token() },
      ),

    getCalibrationReport: (reportId: number) =>
      request<CalibrationReport>(`/api/calibration-reports/${reportId}`, { token: token() }),

    listExports: () => request<ExportList>('/api/exports', { token: token() }),

    listChipExports: (chipId: number) =>
      request<ExportList>(`/api/chips/${chipId}/exports`, { token: token() }),

    downloadExport: (name: string, signal?: AbortSignal): Promise<DownloadResult> =>
      requestDownload(`/api/exports/download?${new URLSearchParams({ name }).toString()}`, {
        token: token(),
        signal,
      }),
  };
}

export type Api = ReturnType<typeof createApi>;
