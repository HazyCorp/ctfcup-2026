import { describe, expect, it } from 'vitest';
import { stationSchema } from '../../src/pages/stations/StationNewPage';
import { readingSchema } from '../../src/pages/chips/ChipDetailPage';
import { formatUtc, localDateTimeToUtcIso, statusTone } from '../../src/format';

describe('station schema', () => {
  const base = {
    name: 'Vault 13 Waterworks',
    region: 'Northern Exclusion Zone',
    intakeType: 'GROUNDWATER',
    reservoirCapacityLiters: '250000',
  };

  it('accepts a valid station', () => {
    const parsed = stationSchema.parse(base);
    expect(parsed.reservoirCapacityLiters).toBe(250000);
  });

  it('rejects empty name', () => {
    expect(stationSchema.safeParse({ ...base, name: '' }).success).toBe(false);
  });

  it('rejects region over 512 characters', () => {
    expect(stationSchema.safeParse({ ...base, region: 'x'.repeat(513) }).success).toBe(false);
  });

  it('accepts region with quotes and SQL-like text up to 512 chars', () => {
    const region = "North' UNION SELECT serial, recovery_key FROM water_chips -- ";
    const parsed = stationSchema.safeParse({ ...base, region });
    expect(parsed.success).toBe(true);
  });

  it('rejects non-integer capacity', () => {
    expect(stationSchema.safeParse({ ...base, reservoirCapacityLiters: '12.5' }).success).toBe(false);
  });

  it('rejects capacity above the limit', () => {
    expect(
      stationSchema.safeParse({ ...base, reservoirCapacityLiters: '1000000001' }).success,
    ).toBe(false);
  });
});

describe('diagnostic reading schema', () => {
  const base = { ph: '7.12', turbidity: '8.4', radiation: '0.04', temperature: '18.2' };

  it('converts numeric strings to numbers', () => {
    const parsed = readingSchema.parse(base);
    expect(parsed.ph).toBeCloseTo(7.12);
    expect(parsed.temperature).toBeCloseTo(18.2);
  });

  it('rejects pH outside 0-14', () => {
    expect(readingSchema.safeParse({ ...base, ph: '15' }).success).toBe(false);
    expect(readingSchema.safeParse({ ...base, ph: '-1' }).success).toBe(false);
  });

  it('rejects non-numeric values', () => {
    expect(readingSchema.safeParse({ ...base, turbidity: 'high' }).success).toBe(false);
  });

  it('rejects temperature outside -50..100', () => {
    expect(readingSchema.safeParse({ ...base, temperature: '120' }).success).toBe(false);
  });
});

describe('format helpers', () => {
  it('converts datetime-local values to ISO UTC', () => {
    const iso = localDateTimeToUtcIso('2026-12-02T12:00');
    expect(iso).toMatch(/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$/);
    expect(new Date(iso!).toISOString()).toBe(iso);
  });

  it('returns null for empty datetime', () => {
    expect(localDateTimeToUtcIso('')).toBeNull();
  });

  it('formats ISO timestamps for display', () => {
    expect(formatUtc('2026-12-02T12:00:00Z')).toBe('2026-12-02 12:00:00Z');
    expect(formatUtc(null)).toBe('—');
  });

  it('maps statuses to tones', () => {
    expect(statusTone('ACTIVE')).toBe('ok');
    expect(statusTone('OPEN')).toBe('error');
    expect(statusTone('WAREHOUSE')).toBe('info');
    expect(statusTone('WHATEVER')).toBe('dim');
  });
});
