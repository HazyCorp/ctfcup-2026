export const KEY = "ws_token";

export async function api(path, opts = {}) {
  const headers = Object.assign({ "Content-Type": "application/json" }, opts.headers || {});
  const token = typeof window !== "undefined" ? localStorage.getItem(KEY) : null;
  if (token) {
    headers.Authorization = "Bearer " + token;
  }
  const res = await fetch(path, Object.assign({}, opts, { headers }));
  let body = null;
  try {
    body = await res.json();
  } catch (err) {}
  return { status: res.status, body };
}

export function authed() {
  return typeof window !== "undefined" && !!localStorage.getItem(KEY);
}
