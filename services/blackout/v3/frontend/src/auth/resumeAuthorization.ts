export function resumeAuthorization(redirect: unknown) {
  if (typeof redirect !== 'string' || !redirect.startsWith('/oauth2/authorize?')) return false;
  const target = new URL(redirect, location.origin);
  if (target.origin !== location.origin || target.pathname !== '/oauth2/authorize') return false;
  location.assign(target.href);
  return true;
}
