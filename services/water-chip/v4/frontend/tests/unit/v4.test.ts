import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError, requestDownload, triggerBrowserDownload } from '../../src/api/client';

describe('export download client', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  function downloadResponse(disposition: string | null, body = 'file-content'): Response {
    const headers = new Headers({ 'Content-Type': 'text/plain; charset=UTF-8' });
    if (disposition !== null) {
      headers.set('Content-Disposition', disposition);
    }
    return new Response(body, { status: 200, headers });
  }

  it('passes the export name verbatim via query encoding', async () => {
    const spy = vi.fn().mockResolvedValue(downloadResponse('attachment; filename="x.log"'));
    vi.stubGlobal('fetch', spy);
    const name = '../operator/WC-001042.log';
    await requestDownload(`/api/exports/download?${new URLSearchParams({ name }).toString()}`, {
      token: 't',
    });
    const url = String(spy.mock.calls[0][0]);
    expect(url).toContain(`name=${encodeURIComponent(name).replace(/%2F/g, '%2F')}`);
    expect(decodeURIComponent(url)).toContain('../operator/WC-001042.log');
  });

  it('extracts a safe basename from Content-Disposition', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(downloadResponse('attachment; filename="WC-001042.log"')),
    );
    const result = await requestDownload('/api/exports/download?name=x');
    expect(result.fileName).toBe('WC-001042.log');
    expect(result.blob.size).toBe('file-content'.length);
  });

  it('falls back to null fileName when the header is missing', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(downloadResponse(null)));
    const result = await requestDownload('/api/exports/download?name=x');
    expect(result.fileName).toBeNull();
  });

  it('maps download errors to ApiError with stable code', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockResolvedValue(
        new Response(JSON.stringify({ error: { code: 'EXPORT_NOT_FOUND', message: 'gone' } }), {
          status: 404,
          headers: { 'Content-Type': 'application/json' },
        }),
      ),
    );
    const failure = await requestDownload('/api/exports/download?name=x').catch((e) => e);
    expect(failure).toBeInstanceOf(ApiError);
    expect((failure as ApiError).code).toBe('EXPORT_NOT_FOUND');
  });

  it('triggers a browser download and revokes the object URL', () => {
    const createUrl = vi.fn().mockReturnValue('blob:mock');
    const revokeUrl = vi.fn();
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: createUrl, revokeObjectURL: revokeUrl }));
    const click = vi.fn();
    const originalCreate = document.createElement.bind(document);
    vi.spyOn(document, 'createElement').mockImplementation((tag: string) => {
      const el = originalCreate(tag);
      if (tag === 'a') {
        (el as HTMLAnchorElement).click = click;
      }
      return el;
    });
    triggerBrowserDownload(new Blob(['x']), 'WC-001042.log');
    expect(createUrl).toHaveBeenCalledTimes(1);
    expect(click).toHaveBeenCalledTimes(1);
    expect(revokeUrl).toHaveBeenCalledWith('blob:mock');
  });
});
