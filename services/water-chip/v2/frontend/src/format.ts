export function formatUtc(value: string | null | undefined): string {
  if (!value) {
    return '—';
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return value;
  }
  return date.toISOString().replace('.000Z', 'Z').replace('T', ' ');
}

export function formatNumber(value: number | null | undefined): string {
  if (value === null || value === undefined) {
    return '—';
  }
  return String(value);
}

/** Convert a `datetime-local` input value into an ISO-8601 UTC timestamp. */
export function localDateTimeToUtcIso(value: string): string | null {
  if (!value) {
    return null;
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return null;
  }
  return date.toISOString();
}

export function statusTone(status: string | null | undefined): 'ok' | 'warn' | 'error' | 'info' | 'dim' {
  switch (status) {
    case 'ACTIVE':
    case 'NORMAL':
    case 'RESOLVED':
    case 'LOW':
    case 'ok':
      return 'ok';
    case 'INSTALLED':
    case 'MAINTENANCE':
    case 'ACKNOWLEDGED':
    case 'CONTAMINATED':
    case 'MEDIUM':
      return 'warn';
    case 'CRITICAL':
    case 'HIGH':
    case 'OPEN':
      return 'error';
    case 'WAREHOUSE':
      return 'info';
    default:
      return 'dim';
  }
}
