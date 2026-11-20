(function () {
  var KEY = 'ws_token';
  var API = window.WS_API || (location.protocol + '//' + location.hostname + ':8081');
  function $(id) { return document.getElementById(id); }
  function navLogin(ev) {
    if (ev && ev.preventDefault) ev.preventDefault();
    localStorage.removeItem(KEY);
    render(false);
    if (location.pathname === '/cabinet') location.replace('/login');
  }
  function render(authed) {
    $('nav-cabinet').hidden = !authed;
    $('nav-logout').hidden = !authed;
    $('nav-login').hidden = authed;
    $('nav-register').hidden = authed;
  }
  render(false);
  $('nav-logout').addEventListener('click', navLogin);

  if (!localStorage.getItem(KEY)) return;
  fetch(API + '/api/context', {
    headers: { Authorization: 'Bearer ' + localStorage.getItem(KEY) }
  }).then(function (res) {
    if (res.status === 401) {
      localStorage.removeItem(KEY);
      render(false);
    } else {
      render(true);
    }
  }).catch(function () {

    render(true);
  });
})();
