export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
    public code?: string,
  ) {
    super(message);
  }
}

let csrf: string | undefined;

export let organizationId = '';

export function setOrganization(id: string) {
  organizationId = id;
}

export async function api<T = any>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers);

  if (organizationId) headers.set('X-Organization-Id', organizationId);
  if (options.body && !(options.body instanceof FormData) && !headers.has('Content-Type'))
    headers.set('Content-Type', 'application/json');

  if (options.method && !['GET', 'HEAD'].includes(options.method.toUpperCase())) {
    if (!csrf) {
      const r = await fetch('/api/auth/csrf', { credentials: 'same-origin' });
      const j = await r.json();

      csrf = j.token;
    }

    if (csrf) headers.set('X-CSRF-TOKEN', csrf);
  }

  const response = await fetch(path, { ...options, headers, credentials: 'same-origin' });
  const data = response.status === 204 ? null : await response.json().catch(() => null);

  if (!response.ok) {
    if (response.status === 403) csrf = undefined;

    throw new ApiError(
      response.status,
      data?.error?.message || data?.message || `Ошибка запроса (${response.status})`,
      data?.error?.code,
    );
  }

  if (
    path.includes('/auth/login') ||
    path.includes('/auth/logout') ||
    path.includes('/auth/register') ||
    path.includes('/auth/password')
  )
    csrf = undefined;

  return data;
}

export const post = <T = any>(path: string, data: unknown) =>
  api<T>(path, { method: 'POST', body: JSON.stringify(data) });

export const patch = <T = any>(path: string, data: unknown) =>
  api<T>(path, { method: 'PATCH', body: JSON.stringify(data) });
