export class ApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

export interface SessionInfo {
  token: string;
}

type UnauthorizedHandler = () => void;

let unauthorizedHandler: UnauthorizedHandler | null = null;

export function setUnauthorizedHandler(handler: UnauthorizedHandler | null): void {
  unauthorizedHandler = handler;
}

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PATCH' | 'DELETE';
  body?: unknown;
  token?: string | null;
  signal?: AbortSignal;
  response?: 'json' | 'text' | 'blob' | 'auto';
}

function isErrorBody(value: unknown): value is { error: { code: string; message: string } } {
  return (
    typeof value === 'object' &&
    value !== null &&
    'error' in value &&
    typeof (value as { error: unknown }).error === 'object' &&
    (value as { error: { code?: unknown } }).error !== null &&
    typeof (value as { error: { code?: unknown } }).error.code === 'string'
  );
}

export async function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { method = 'GET', body, token = null, signal, response = 'auto' } = options;

  const headers: Record<string, string> = { Accept: 'application/json' };
  if (token) {
    headers.Authorization = `Bearer ${token}`;
  }
  let payload: BodyInit | undefined;
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    payload = JSON.stringify(body);
  }

  let res: Response;
  try {
    res = await fetch(path, { method, headers, body: payload, signal });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    throw new ApiError(0, 'NETWORK_ERROR', 'Station uplink unavailable');
  }

  if (res.status === 401) {
    unauthorizedHandler?.();
  }

  if (res.status === 204) {
    return undefined as T;
  }

  const mode =
    response === 'auto'
      ? (res.headers.get('Content-Type') ?? '').includes('application/json')
        ? 'json'
        : 'text'
      : response;

  if (mode === 'blob') {
    if (!res.ok) {
      let code = 'INTERNAL_ERROR';
      let message = `Request failed with status ${res.status}`;
      try {
        const parsed: unknown = await res.clone().json();
        if (isErrorBody(parsed)) {
          code = parsed.error.code;
          message = parsed.error.message;
        }
      } catch {
        // non-JSON error body
      }
      throw new ApiError(res.status, code, message);
    }
    return (await res.blob()) as T;
  }

  const text = await res.text();
  let data: unknown = null;
  if (mode === 'json' && text.length > 0) {
    try {
      data = JSON.parse(text);
    } catch {
      throw new ApiError(res.status, 'MALFORMED_RESPONSE', 'Station returned malformed data');
    }
  } else if (mode === 'text') {
    data = text;
  }

  if (!res.ok) {
    if (isErrorBody(data)) {
      throw new ApiError(res.status, data.error.code, data.error.message);
    }
    throw new ApiError(res.status, 'INTERNAL_ERROR', `Request failed with status ${res.status}`);
  }

  return data as T;
}

export interface DownloadResult {
  blob: Blob;
  fileName: string | null;
}

export async function requestDownload(
  path: string,
  options: { token?: string | null; signal?: AbortSignal } = {},
): Promise<DownloadResult> {
  const headers: Record<string, string> = {};
  if (options.token) {
    headers.Authorization = `Bearer ${options.token}`;
  }
  let res: Response;
  try {
    res = await fetch(path, { method: 'GET', headers, signal: options.signal });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error;
    }
    throw new ApiError(0, 'NETWORK_ERROR', 'Station uplink unavailable');
  }
  if (res.status === 401) {
    unauthorizedHandler?.();
  }
  if (!res.ok) {
    let code = 'INTERNAL_ERROR';
    let message = `Request failed with status ${res.status}`;
    try {
      const parsed: unknown = await res.json();
      if (isErrorBody(parsed)) {
        code = parsed.error.code;
        message = parsed.error.message;
      }
    } catch {
      // non-JSON error body
    }
    throw new ApiError(res.status, code, message);
  }
  const disposition = res.headers.get('Content-Disposition') ?? '';
  const match = /filename="?([^";]+)"?/i.exec(disposition);
  let fileName: string | null = null;
  if (match) {
    const raw = match[1];
    const base = raw.split(/[\\/]/).pop();
    fileName = base && base.length > 0 ? base : null;
  }
  return { blob: await res.blob(), fileName };
}

export function triggerBrowserDownload(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  try {
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = fileName;
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
  } finally {
    URL.revokeObjectURL(url);
  }
}
