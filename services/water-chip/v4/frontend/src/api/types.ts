export interface Operator {
  id: number;
  callsign: string;
  createdAt: string;
}

export interface AuthResponse {
  operator: Operator;
  token: string;
}

export interface OwnerRef {
  id: number;
  callsign: string;
}

export interface Station {
  id: number;
  name: string;
  region: string;
  intakeType: string;
  reservoirCapacityLiters: number;
  owner: OwnerRef;
  createdAt: string;
}

export interface ChipOnStation {
  id: number;
  serial: string;
  model: string;
  status: string;
}

export interface StationCard extends Station {
  chips: ChipOnStation[];
}

export interface Firmware {
  id: number;
  version: string;
  compatibleModel: string;
  deprecated: boolean;
  releaseNotes: string;
  supportedModes: string[];
}

export interface FirmwareRef {
  id: number;
  version: string;
  compatibleModel: string;
}

export interface ChipSummary {
  id: number;
  serial: string;
  model: string;
  status: string;
  stationId: number | null;
  owner: OwnerRef;
}

export interface ChipTechnical extends ChipSummary {
  settlement: string;
  purificationMode: string;
  firmware: FirmwareRef | null;
  createdAt: string;
  updatedAt: string;
  lastDiagnosticStatus: string | null;
  lastQualityIndex: number | null;
}

export interface ChipMaintenance extends ChipTechnical {
  recoveryKey: string;
}

export interface DiagnosticReport {
  id: number;
  chipId: number;
  ph: number;
  turbidity: number;
  radiation: number;
  temperature: number;
  qualityIndex: number;
  filterWearPercent: number;
  status: string;
  failureRisk: string;
  recommendedMode: string;
  diagnostic: string;
  createdAt: string;
}

export interface Incident {
  id: number;
  chipId: number;
  reportId: number | null;
  type: string;
  status: string;
  comment: string | null;
  createdAt: string;
  updatedAt: string;
  resolvedAt: string | null;
}

export interface DiagnosticRunResponse {
  report: DiagnosticReport;
  incident: Incident | null;
}

export interface HealthResponse {
  status: string;
}

export interface TelemetrySample {
  id: number;
  chipId: number;
  ph: number;
  turbidity: number;
  radiation: number;
  temperature: number;
  comment: string;
  measuredAt: string;
  createdAt: string;
}

export interface TelemetrySamplesResponse {
  samples: TelemetrySample[];
}

export interface ChipStatusResponse {
  chipId: number;
  chipStatus: string;
  latestSample: {
    id: number;
    ph: number;
    turbidity: number;
    radiation: number;
    temperature: number;
    comment: string;
    measuredAt: string;
  } | null;
  evaluation: {
    qualityIndex: number;
    filterWearPercent: number;
    status: string;
    failureRisk: string;
    recommendedMode: string;
  } | null;
  openIncidents: number;
}

export interface RegionalReportSummary {
  id: number;
  sourceStationId: number;
  region: string;
  createdAt: string;
}

export interface RegionalReportRow {
  stationName: string;
  chipSerial: string;
  settlement: string;
  comment: string;
  turbidity: number;
}

export interface RegionalReportFull {
  id: number;
  sourceStationId: number;
  region: string;
  rows: RegionalReportRow[];
  createdAt: string;
}

export interface CalibrationProfile {
  id: number;
  name: string;
  className: string;
  createdAt: string;
}

export interface CalibrationReport {
  id: number;
  profileId: number;
  chipSerial: string;
  status: string;
  diagnostic: string;
  createdAt: string;
}

export interface ExportEntry {
  name: string;
  chipSerial: string;
  size: number;
  createdAt: string;
}

export interface ExportList {
  exports: ExportEntry[];
}

export const INTAKE_TYPES = ['SURFACE', 'GROUNDWATER', 'RECLAIMED'] as const;
export const CHIP_MODELS = ['AQUAPUR_13', 'MOLE_8'] as const;
export const PURIFICATION_MODES = ['CHARCOAL', 'REVERSE_OSMOSIS', 'UV', 'MULTI_STAGE'] as const;
export const CHIP_STATUSES = ['WAREHOUSE', 'INSTALLED', 'ACTIVE', 'MAINTENANCE', 'DECOMMISSIONED'] as const;
export const INCIDENT_STATUSES = ['OPEN', 'ACKNOWLEDGED', 'RESOLVED'] as const;
export const INCIDENT_TYPES = ['RADIATION', 'OVERHEATING', 'CONTAMINATION', 'FILTER_WEAR'] as const;
