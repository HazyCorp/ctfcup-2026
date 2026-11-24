(function () {
  var KEY = 'ws_token';
  var API = window.WS_API || (location.protocol + '//' + location.hostname + ':8081');
  var ADMIN = window.WS_ADMIN_URL || (location.protocol + '//' + location.hostname + ':8082');
  function $(id) { return document.getElementById(id); }
  function navLogin(ev) {
    if (ev && ev.preventDefault) ev.preventDefault();
    localStorage.removeItem(KEY);
    render(false, false);
    if (location.pathname === '/cabinet') location.replace('/login');
  }
  function render(authed, admin) {
    $('nav-cabinet').hidden = !authed;
    $('nav-logout').hidden = !authed;
    $('nav-login').hidden = authed;
    $('nav-register').hidden = authed;
    $('nav-admin').href = ADMIN + '/';
    $('nav-admin').hidden = !admin;
  }
  render(false, false);
  $('nav-logout').addEventListener('click', navLogin);

  if (!localStorage.getItem(KEY)) return;
  fetch(API + '/api/context', {
    headers: { Authorization: 'Bearer ' + localStorage.getItem(KEY) }
  }).then(function (res) {
    if (res.status === 401) {
      localStorage.removeItem(KEY);
      render(false, false);
      return null;
    }
    return res.json();
  }).then(function (body) {
    if (!body) return;
    render(true, !!body.is_admin);
  }).catch(function () {
    render(true, false);
  });
})();
