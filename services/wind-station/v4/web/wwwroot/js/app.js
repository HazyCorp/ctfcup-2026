const WS_TOKEN_KEY = "ws_token";

function wsToken() {
  return localStorage.getItem(WS_TOKEN_KEY) || "";
}

function setWsToken(t) {
  if (t) {
    localStorage.setItem(WS_TOKEN_KEY, t);
  } else {
    localStorage.removeItem(WS_TOKEN_KEY);
  }
}

async function wsApi(path, opts) {
  opts = opts || {};
  const headers = Object.assign({}, opts.headers || {});
  const t = wsToken();
  if (t && !headers["Authorization"]) {
    headers["Authorization"] = "Bearer " + t;
  }
  let res;
  try {
    res = await fetch(path, Object.assign({}, opts, { headers: headers }));
  } catch (e) {
    return { status: 0, body: null };
  }
  let body = null;
  try {
    body = await res.clone().json();
  } catch (e) {}
  if (res.status === 401 && t && location.pathname !== "/login" && location.pathname !== "/register") {
    setWsToken("");
    location.href = "/login";
  }
  return { status: res.status, body: body };
}

function wsMoney(k) {
  return (k / 100).toFixed(2) + " ₽";
}

function wsEsc(s) {
  return String(s == null ? "" : s)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function wsWhenReady(fn) {
  if (document.readyState !== "loading") {
    fn();
  } else {
    document.addEventListener("DOMContentLoaded", fn);
  }
}

wsWhenReady(function () {
  document.querySelectorAll("[data-auth]").forEach(function (el) {
    el.hidden = !wsToken();
  });
  document.querySelectorAll("[data-guest]").forEach(function (el) {
    el.hidden = !!wsToken();
  });
  const logout = document.getElementById("logout-btn");
  if (logout) {
    logout.addEventListener("click", function () {
      setWsToken("");
      location.href = "/";
    });
  }
  if (wsToken()) {
    wsApi("/api/context").then(function (r) {
      if (r.status === 200 && r.body && r.body.is_admin) {
        const link = document.getElementById("admin-link");
        if (link) {
          link.hidden = false;
        }
      }
    });
  }
});
