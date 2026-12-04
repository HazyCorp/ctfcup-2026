import { describe, expect, it, vi, afterEach } from 'vitest';
import { telemetrySchema, timeFilterSchema, toUtcIso } from '../../src/pages/telemetry/telemetrySchema';
import { request } from '../../src/api/client';

describe('telemetry schema', () => {
  const base = {
    ph: '7.12',
    turbidity: '8.4',
    radiation: '0.04',
    temperature: '18.2',
    comment: 'north pump inspection',
    measuredAt: '2026-12-02T12:00',
  };

  it('accepts a valid reading', () => {
    expect(telemetrySchema.safeParse(base).success).toBe(true);
  });

  it('requires a comment', () => {
    expect(telemetrySchema.safeParse({ ...base, comment: '' }).success).toBe(false);
  });

  it('limits comment to 512 characters', () => {
    expect(telemetrySchema.safeParse({ ...base, comment: 'x'.repeat(513) }).success).toBe(false);
  });

  it('requires a valid measurement time', () => {
    expect(telemetrySchema.safeParse({ ...base, measuredAt: '' }).success).toBe(false);
    expect(telemetrySchema.safeParse({ ...base, measuredAt: 'not-a-date' }).success).toBe(false);
  });

  it('converts datetime-local to ISO UTC', () => {
    const iso = toUtcIso(base.measuredAt);
    expect(iso).toBe(new Date(base.measuredAt).toISOString());
  });
});

describe('time filter schema', () => {
  it('accepts empty filters', () => {
    expect(timeFilterSchema.safeParse({ from: '', to: '', limit: '' }).success).toBe(true);
  });

  it('rejects from > to', () => {
    const result = timeFilterSchema.safeParse({
      from: '2026-12-03T12:00',
      to: '2026-12-02T12:00',
      limit: '50',
    });
    expect(result.success).toBe(false);
  });

  it('accepts a valid range and integer limit', () => {
    const result = timeFilterSchema.safeParse({
      from: '2026-12-02T12:00',
      to: '2026-12-03T12:00',
      limit: '50',
    });
    expect(result.success).toBe(true);
  });
});

describe('stale request cancellation', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('passes the abort signal to fetch and stale requests can be cancelled', async () => {
    let observedSignal: AbortSignal | null = null;
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation((_url: string, init: RequestInit) => {
        observedSignal = init.signal as AbortSignal;
        return new Promise((_resolve, reject) => {
          init.signal?.addEventListener('abort', () =>
            reject(new DOMException('aborted', 'AbortError')),
          );
        });
      }),
    );
    const controller = new AbortController();
    const pending = request('/api/telemetry/search?q=pump', { signal: controller.signal });
    controller.abort();
    await expect(pending).rejects.toMatchObject({ name: 'AbortError' });
    expect(observedSignal).not.toBeNull();
    expect(observedSignal!.aborted).toBe(true);
  });
});
