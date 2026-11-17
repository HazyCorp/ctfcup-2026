import { createContext, useContext } from 'react';

export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
    public code?: string,
  ) {
    super(message);
  }
}

export function createApi(
  organizationId: string,
  signal: AbortSignal,
  onDenied: (status: number) => void,
  refreshIdentity: () => Promise<void>,
) {
  let csrf: string | undefined;

  async function request(path: string, options: RequestInit = {}) {
    const headers = new Headers(options.headers);
    if (organizationId) headers.set('X-Organization-Id', organizationId);

    const response = await fetch(path, {
      ...options,
      headers,
      credentials: 'same-origin',
      cache: 'no-store',
      signal: options.signal ? AbortSignal.any([signal, options.signal]) : signal,
    });
    signal.throwIfAborted();
    if (response.status === 403) csrf = undefined;
    if (response.status === 401 || response.status === 403) onDenied(response.status);
    return response;
  }

  async function api<T = any>(path: string, options: RequestInit = {}): Promise<T> {
    const headers = new Headers(options.headers);
    if (options.body && !(options.body instanceof FormData) && !headers.has('Content-Type'))
      headers.set('Content-Type', 'application/json');

    if (options.method && !['GET', 'HEAD'].includes(options.method.toUpperCase())) {
      csrf ??= (await api<{ token: string }>('/api/auth/csrf')).token;
      headers.set('X-CSRF-TOKEN', csrf);
    }

    const response = await request(path, { ...options, headers });
    const data = response.status === 204 ? null : await response.json().catch(() => null);
    signal.throwIfAborted();
    if (!response.ok)
      throw new ApiError(
        response.status,
        data?.error?.message || data?.message || `Ошибка запроса (${response.status})`,
        data?.error?.code,
      );

    if (path === '/api/auth/password') csrf = undefined;
    return data;
  }

  const post = <T = any>(path: string, data: unknown) =>
    api<T>(path, { method: 'POST', body: JSON.stringify(data) });

  return { api, post, request, organizationId, refreshIdentity };
}

export const ApiContext = createContext<ReturnType<typeof createApi> | null>(null);

export function useApi() {
  const api = useContext(ApiContext);
  if (!api) throw new Error('Missing request scope');
  return api;
}
