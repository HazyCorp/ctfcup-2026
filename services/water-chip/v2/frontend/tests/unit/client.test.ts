import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, request, setUnauthorizedHandler } from '../../src/api/client';

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

describe('api client', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    setUnauthorizedHandler(null);
  });

  it('parses successful JSON responses', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(200, { status: 'ok' })));
    await expect(request<{ status: string }>('/health')).resolves.toEqual({ status: 'ok' });
  });

  it('sends Authorization header when a token is provided', async () => {
    const spy = vi.fn().mockResolvedValue(jsonResponse(200, {}));
    vi.stubGlobal('fetch', spy);
    await request('/api/operators/me', { token: 'secret-token' });
    const headers = (spy.mock.calls[0][1] as RequestInit).headers as Record<string, string>;
    expect(headers.Authorization).toBe('Bearer secret-token');
  });

  it('resolves 204 responses with undefined', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })));
    await expect(request<void>('/api/operators/logout', { method: 'POST' })).resolves.toBeUndefined();
  });

  it('maps server error bodies to ApiError with stable code', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        jsonResponse(409, { error: { code: 'INVALID_CHIP_STATE', message: 'bad transition' } }),
      ),
    );
    const failure = await request('/api/chips/1/activate', { method: 'POST' }).catch((e) => e);
    expect(failure).toBeInstanceOf(ApiError);
    expect((failure as ApiError).code).toBe('INVALID_CHIP_STATE');
    expect((failure as ApiError).status).toBe(409);
    expect((failure as ApiError).message).toBe('bad transition');
  });

  it('notifies the unauthorized handler on 401', async () => {
    const onUnauthorized = vi.fn();
    setUnauthorizedHandler(onUnauthorized);
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(jsonResponse(401, { error: { code: 'UNAUTHORIZED', message: 'no' } })),
    );
    await expect(request('/api/chips')).rejects.toBeInstanceOf(ApiError);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });

  it('does not retry failed requests', async () => {
    const spy = vi.fn().mockResolvedValue(jsonResponse(500, { error: { code: 'INTERNAL_ERROR', message: 'x' } }));
    vi.stubGlobal('fetch', spy);
    await expect(request('/api/chips', { method: 'POST', body: {} })).rejects.toBeInstanceOf(ApiError);
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it('propagates abort errors', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockRejectedValue(new DOMException('aborted', 'AbortError')),
    );
    await expect(request('/api/telemetry/search')).rejects.toMatchObject({ name: 'AbortError' });
  });
});
