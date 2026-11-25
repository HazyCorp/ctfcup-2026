#include "pages.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <ctype.h>

static const char *static_dir(void)
{
    const char *s = getenv("WS_STATIC");
    return (s && *s) ? s : "./static";
}


static void inject_env_script(strbuf *b, const char *env, const char *name)
{
    const char *s = getenv(env);
    if (!s || !*s) return;
    for (const char *p = s; *p; p++)
        if (!isalnum((unsigned char)*p) && !strchr(":/.-_", *p)) return;
    sb_addf(b, "<script>window.%s=\"%s\";</script>\n", name, s);
}

static void api_base_script(strbuf *b)
{
    inject_env_script(b, "WS_API", "WS_API");
    inject_env_script(b, "WS_ADMIN_URL", "WS_ADMIN_URL");
}


void layout(strbuf *b, const char *title, int home)
{
    sb_addf(b,
        "<!DOCTYPE html>\n"
        "<html lang=\"ru\">\n"
        "<head>\n"
        "<meta charset=\"utf-8\">\n"
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
        "<title>%s</title>\n"
        "<link rel=\"stylesheet\" href=\"/static/style.css\">\n",
        title);
    api_base_script(b);
    sb_add(b,
        "</head>\n"
        "<body>\n"
        "<header class=\"top\"><div class=\"wrap\"><nav>\n"
        "<a class=\"brand\" href=\"/\">&#127788; Wind Station</a>\n");
    if (home)
        sb_add(b,
        "<a href=\"#how\">Как это работает</a>\n"
        "<a href=\"#features\">Возможности</a>\n");
    sb_add(b,
        "<a href=\"/feed\">Наблюдения</a>\n"
        "<span class=\"auth\">\n"
        "<a href=\"/cabinet\" id=\"nav-cabinet\" hidden>Кабинет</a>\n"
        "<a href=\"/admin/\" id=\"nav-admin\" hidden>Админка</a>\n"
        "<a href=\"/login\" id=\"nav-login\">Войти</a>\n"
        "<a class=\"cta\" href=\"/register\" id=\"nav-register\">Регистрация</a>\n"
        "<a href=\"/login\" id=\"nav-logout\" hidden>Выйти</a>\n"
        "</span>\n"
        "</nav></div></header>\n"
        "<main>\n");
}

void layout_end(strbuf *b)
{
    sb_add(b,
        "</main>\n"
        "<footer class=\"foot\"><div class=\"wrap\">\n"
        "Wind Station — сеть наблюдателей за погодой · "
        "<a href=\"/providers\">Провайдеры данных</a>\n"
        "</div></footer>\n"
        "<script src=\"/static/auth-nav.js\"></script>\n"
        "</body>\n"
        "</html>\n");
}


static void hero(strbuf *b)
{
    sb_add(b, "<section class=\"hero\"><div class=\"wrap\">");
    sb_add(b,
        "<h1>Погода начинается здесь</h1>\n"
        "<p class=\"sub\">Wind Station — сообщество метеонаблюдателей: заводи свою "
        "станцию, публикуй показания, следи за прогнозами и обсуждай погоду "
        "в живом чате.</p>\n"
        "<p class=\"actions\"><a class=\"btn primary\" href=\"/register\">Завести станцию</a>"
        "<a class=\"btn\" href=\"/login\">У меня уже есть аккаунт</a></p>\n"
        "<ul class=\"stats\">\n"
        "<li><b>12 480</b><span>станций</span></li>\n"
        "<li><b>3,1 млн</b><span>наблюдений</span></li>\n"
        "<li><b>96</b><span>стран</span></li>\n"
        "</ul>\n"
        "</div></section>\n");
}

static void features(strbuf *b)
{
    sb_add(b,
        "<section id=\"features\" class=\"features\"><div class=\"wrap\">"
        "<h2>Что умеет Wind Station</h2>\n"
        "<div class=\"grid\">\n"
        "<article class=\"card\">\n"
        "<h3>Метеостанции</h3>\n"
        "<p>Регистрируй станцию в любой точке мира: ветер, температура, "
        "давление, влажность и осадки — всё в одном профиле.</p>\n"
        "</article>\n"
        "<article class=\"card\">\n"
        "<h3>Наблюдения и отчёты</h3>\n"
        "<p>Публикуй показания, строй сводки по дням и неделям, сравнивай "
        "их со станциями соседей по региону.</p>\n"
        "</article>\n"
        "<article class=\"card\">\n"
        "<h3>Чат наблюдателей</h3>\n"
        "<p>Комнаты «Прогнозы» и «Штормы»: предупреждай о фронтах, "
        "делись аномалиями и спорь о климате в реальном времени.</p>\n"
        "</article>\n"
        "</div></div></section>\n");
}

static void how(strbuf *b)
{
    sb_add(b,
        "<section id=\"how\" class=\"how\"><div class=\"wrap\">"
        "<h2>Как это работает</h2>\n"
        "<ol class=\"steps\">\n"
        "<li><b>Регистрация.</b> Создаёшь аккаунт — станцию можно завести "
        "прямо из личного кабинета.</li>\n"
        "<li><b>Наблюдения.</b> Заносишь показания вручную или подтягиваешь "
        "с внешнего метеo-провайдера.</li>\n"
        "<li><b>Сообщество.</b> Данные попадают в <a href=\"/feed\">общую "
        "ленту</a>, обсуждение — в чат.</li>\n"
        "</ol>\n"
        "</div></section>\n");
}


static void js_head(strbuf *b, const char *mode)
{
    sb_add(b,
"<script>\n"
"(function () {\n"
"var API = window.WS_API || '';\n"
"var KEY = 'ws_token';\n"
"function $(id) { return document.getElementById(id); }\n");
    if (mode)
        sb_addf(b, "var MODE = '%s';\n", mode);
    sb_add(b,
"async function api(path, opts) {\n"
"  opts = opts || {};\n"
"  opts.headers = opts.headers || {};\n"
"  opts.headers['Content-Type'] = 'application/json';\n"
"  var t = localStorage.getItem(KEY);\n"
"  if (t) opts.headers['Authorization'] = 'Bearer ' + t;\n"
"  var res = await fetch(API + path, opts);\n"
"  var body = null;\n"
"  try { body = await res.json(); } catch (e) {}\n"
"  return { status: res.status, body: body };\n"
"}\n");
}


static void auth_script(strbuf *b, const char *mode)
{
    js_head(b, mode);
    sb_add(b,
"function msg(text, ok) {\n"
"  var m = $('msg');\n"
"  m.textContent = text || '';\n"
"  m.className = ok ? 'ok' : 'err';\n"
"  m.hidden = !text;\n"
"}\n"
"function errText(r) {\n"
"  if (MODE === 'register' && r.status === 409) return 'Такое имя уже занято.';\n"
"  if (r.status === 401) return 'Неверный логин или пароль.';\n"
"  if (r.status === 400 || r.status === 422) return 'Логин — от 3 символов, пароль — от 6.';\n"
"  return 'Бэкенд недоступен. Попробуйте позже.';\n"
"}\n"
"if (localStorage.getItem(KEY)) {\n"
"  api('/api/context').then(function (r) {\n"
"    if (r.status === 200) location.replace('/cabinet');\n"
"    else if (r.status === 401) localStorage.removeItem(KEY);\n"
"  }).catch(function () {});\n"
"}\n"
"$('authform').addEventListener('submit', function (ev) {\n"
"  ev.preventDefault();\n"
"  var f = new FormData(ev.target);\n"
"  msg('', true);\n"
"  api('/api/' + MODE, {\n"
"    method: 'POST',\n"
"    body: JSON.stringify({ username: f.get('username'), password: f.get('password') })\n"
"  }).then(function (r) {\n"
"    if (r.status === 200 && r.body && r.body.token) {\n"
"      localStorage.setItem(KEY, r.body.token);\n"
"      location.replace('/cabinet');\n"
"      return;\n"
"    }\n"
"    msg(errText(r), false);\n"
"  }).catch(function () { msg(errText({ status: 0 }), false); });\n"
"});\n"
"})();\n"
"</script>\n");
}


static void cabinet_script(strbuf *b)
{
    js_head(b, NULL);
    sb_add(b,
"function toLogin() { localStorage.removeItem(KEY); location.replace('/login'); }\n"
"function setMsg(id, text, ok) {\n"
"  var m = $(id);\n"
"  m.textContent = text || '';\n"
"  m.className = ok ? 'ok' : 'err';\n"
"  m.hidden = !text;\n"
"}\n"
"function obsmsg(text, ok) { setMsg('obsmsg', text, ok); }\n"
"function tmsg(text, ok) { setMsg('ticketmsg', text, ok); }\n"
"if (!localStorage.getItem(KEY)) { location.replace('/login'); return; }\n"
"async function loadObservations() {\n"
"  var r = await api('/api/observations');\n"
"  if (r.status !== 200 || !Array.isArray(r.body)) return;\n"
"  var tb = $('obs-rows');\n"
"  tb.textContent = '';\n"
"  r.body.forEach(function (o) {\n"
"    var tr = document.createElement('tr');\n"
"    [o.city, new Date(o.created * 1000).toLocaleString('ru-RU'), o.temperature, o.wind_speed, o.pressure, o.humidity, o.precipitation]\n"
"      .forEach(function (v) {\n"
"        var td = document.createElement('td');\n"
"        td.textContent = v;\n"
"        tr.appendChild(td);\n"
"      });\n"
"    tb.appendChild(tr);\n"
"  });\n"
"  $('obs-empty').hidden = r.body.length > 0;\n"
"}\n"
"$('obsform').addEventListener('submit', function (ev) {\n"
"  ev.preventDefault();\n"
"  var f = new FormData(ev.target);\n"
"  obsmsg('', true);\n"
"  api('/api/observations', {\n"
"    method: 'POST',\n"
"    body: JSON.stringify({\n"
"      city: f.get('city'),\n"
"      temperature: parseFloat(f.get('temperature')),\n"
"      wind_speed: parseFloat(f.get('wind_speed')),\n"
"      pressure: parseFloat(f.get('pressure')),\n"
"      humidity: parseFloat(f.get('humidity')),\n"
"      precipitation: parseFloat(f.get('precipitation'))\n"
"    })\n"
"  }).then(function (r) {\n"
"    if (r.status === 200) { ev.target.reset(); obsmsg('Показания записаны.', true); loadObservations(); }\n"
"    else if (r.status === 401) toLogin();\n"
"    else obsmsg(r.status === 422 ? 'Проверь значения: нужны числа в допустимых пределах.' : 'Бэкенд недоступен. Попробуйте позже.', false);\n"
"  }).catch(function () { obsmsg('Бэкенд недоступен. Попробуйте позже.', false); });\n"
"});\n"
"function renderTickets(rows, emptyText) {\n"
"  var ul = $('tresults');\n"
"  ul.textContent = '';\n"
"  rows.forEach(function (t) {\n"
"    var li = document.createElement('li');\n"
"    li.textContent = '#' + t.id + ' · ' + new Date(t.created * 1000).toLocaleString('ru-RU') + ' · ' + t.text;\n"
"    ul.appendChild(li);\n"
"  });\n"
"  ul.hidden = rows.length === 0;\n"
"  var em = $('t-empty');\n"
"  em.textContent = emptyText;\n"
"  em.hidden = rows.length > 0;\n"
"}\n"
"async function loadTickets() {\n"
"  var r = await api('/api/tickets');\n"
"  if (r.status === 401) { toLogin(); return; }\n"
"  if (r.status !== 200 || !Array.isArray(r.body)) return;\n"
"  var has = r.body.length > 0;\n"
"  $('tlist-card').hidden = !has;\n"
"  if (has) { $('tq').value = ''; renderTickets(r.body, 'Ничего не найдено'); }\n"
"}\n"
"$('tsearchform').addEventListener('submit', function (ev) {\n"
"  ev.preventDefault();\n"
"  var v = $('tq').value.trim();\n"
"  if (!v) { loadTickets(); return; }\n"
"  api('/api/tickets?q=' + encodeURIComponent(v)).then(function (r) {\n"
"    if (r.status === 401) { toLogin(); return; }\n"
"    if (r.status !== 200 || !Array.isArray(r.body)) { tmsg('Ничего не найдено.', false); return; }\n"
"    renderTickets(r.body, 'Ничего не найдено');\n"
"  }).catch(function () { tmsg('Бэкенд недоступен.', false); });\n"
"});\n"
"$('ticketform').addEventListener('submit', function (ev) {\n"
"  ev.preventDefault();\n"
"  var f = new FormData(ev.target);\n"
"  tmsg('', true);\n"
"  api('/api/tickets', { method: 'POST', body: JSON.stringify({ text: f.get('text') }) })\n"
"  .then(function (r) {\n"
"    if (r.status === 200) { ev.target.reset(); tmsg('Заявка отправлена.', true); loadTickets(); }\n"
"    else if (r.status === 401) toLogin();\n"
"    else tmsg(r.status === 422 ? 'Опишите проблему подробнее (от 3 символов).' : 'Бэкенд недоступен. Попробуйте позже.', false);\n"
"  }).catch(function () { tmsg('Бэкенд недоступен. Попробуйте позже.', false); });\n"
"});\n"
"api('/api/context').then(function (r) {\n"
"  if (r.status === 401) { toLogin(); return; }\n"
"  if (r.status !== 200 || !r.body) {\n"
"    obsmsg('Не удалось загрузить кабинет. Обновите страницу.', false);\n"
"    $('cabinet').hidden = false;\n"
"    return;\n"
"  }\n"
"  $('who').textContent = r.body.username;\n"
"  $('ctx').textContent = r.body.context;\n"
"  $('cabinet').hidden = false;\n"
"  loadObservations();\n"
"  loadTickets();\n"
"}).catch(function () {\n"
"  obsmsg('Бэкенд недоступен. Попробуйте позже.', false);\n"
"  $('cabinet').hidden = false;\n"
"});\n"
"$('logout').addEventListener('click', toLogin);\n"
"})();\n"
"</script>\n");
}

static void auth_page(int fd, int is_register)
{
    strbuf b;
    sb_init(&b);
    layout(&b, is_register ? "Регистрация — Wind Station"
                           : "Вход — Wind Station", 0);
    sb_addf(&b,
        "<section class=\"authpage\"><div class=\"wrap\">\n"
        "<div class=\"card auth-card\" id=\"panel\">\n"
        "<h1>%s</h1>\n"
        "<p class=\"sub\">%s</p>\n"
        "<form id=\"authform\" autocomplete=\"on\">\n"
        "<label>Логин<input name=\"username\" minlength=\"3\" maxlength=\"64\" required autofocus></label>\n"
        "<label>Пароль<input name=\"password\" type=\"password\" minlength=\"6\" maxlength=\"128\" required></label>\n"
        "<button class=\"btn primary\" type=\"submit\">%s</button>\n"
        "</form>\n"
        "<p class=\"switch\">%s</p>\n"
        "<div id=\"msg\" hidden></div>\n"
        "</div>\n"
        "</div></section>\n",
        is_register ? "Регистрация" : "Вход",
        is_register ? "Заведите аккаунт наблюдателя — свою станцию "
                      "сможете добавить сразу после регистрации."
                    : "С возвращением, наблюдатель. Прогнозы сами себя "
                      "не обсудят.",
        is_register ? "Зарегистрироваться" : "Войти",
        is_register ? "Уже с нами? <a href=\"/login\">Войти</a>"
                    : "Ещё нет аккаунта? <a href=\"/register\">Зарегистрироваться</a>");
    auth_script(&b, is_register ? "register" : "login");
    layout_end(&b);
    resp_html(fd, &b);
    sb_free(&b);
}


static void feed_script(strbuf *b)
{
    js_head(b, NULL);
    sb_add(b,
"function msg(text, ok) {\n"
"  var m = $('feed-msg');\n"
"  m.textContent = text || '';\n"
"  m.className = ok ? 'ok' : 'err';\n"
"  m.hidden = !text;\n"
"}\n"
"async function loadFeed() {\n"
"  var r = await api('/api/feed');\n"
"  if (r.status !== 200 || !Array.isArray(r.body)) { msg('Бэкенд недоступен. Попробуйте позже.', false); return; }\n"
"  var tb = $('feed-rows');\n"
"  tb.textContent = '';\n"
"  r.body.forEach(function (o) {\n"
"    var tr = document.createElement('tr');\n"
"    [o.username, o.city, new Date(o.created * 1000).toLocaleString('ru-RU'), o.temperature, o.wind_speed, o.pressure, o.humidity, o.precipitation]\n"
"      .forEach(function (v) {\n"
"        var td = document.createElement('td');\n"
"        td.textContent = v;\n"
"        tr.appendChild(td);\n"
"      });\n"
"    tb.appendChild(tr);\n"
"  });\n"
"  $('feed-empty').hidden = r.body.length > 0;\n"
"}\n"
"$('refresh').addEventListener('click', loadFeed);\n"
"loadFeed();\n"
"setInterval(loadFeed, 30000);\n"
"})();\n"
"</script>\n");
}

void p_feed(int fd)
{
    strbuf b;
    sb_init(&b);
    layout(&b, "Наблюдения — Wind Station", 0);
    sb_add(&b,
        "<section class=\"authpage\"><div class=\"wrap\">\n"
        "<div class=\"card feed-card\">\n"
        "<h1>Общая лента наблюдений</h1>\n"
        "<p class=\"sub\">Свежие показания станций сообщества — последние 50. "
        "Свои заносит <a href=\"/cabinet\">личный кабинет</a>.</p>\n"
        "<table class=\"obs\">\n"
        "<thead><tr><th>Наблюдатель</th><th>Город</th><th>Когда</th><th>&#176;C</th><th>м/с</th>"
        "<th>гПа</th><th>%</th><th>мм</th></tr></thead>\n"
        "<tbody id=\"feed-rows\"></tbody>\n"
        "</table>\n"
        "<p class=\"sub\" id=\"feed-empty\">Пока никто не занёс показаний.</p>\n"
        "<div id=\"feed-msg\" hidden></div>\n"
        "<button class=\"btn\" id=\"refresh\" type=\"button\">Обновить</button>\n"
        "</div>\n"
        "</div></section>\n");
    feed_script(&b);
    layout_end(&b);
    resp_html(fd, &b);
    sb_free(&b);
}

void p_login(int fd) { auth_page(fd, 0); }
void p_register(int fd) { auth_page(fd, 1); }

void p_cabinet(int fd)
{
    strbuf b;
    sb_init(&b);
    layout(&b, "Личный кабинет — Wind Station", 0);
    sb_add(&b,
        "<section class=\"authpage\"><div class=\"wrap\">\n"
        "<div id=\"cabinet\" hidden>\n"
        "<div class=\"card auth-card\">\n"
        "<h2>Личный кабинет</h2>\n"
        "<p class=\"sub\">Наблюдатель: <b id=\"who\"></b></p>\n"
        "<h3>Новые наблюдения</h3>\n"
        "<form id=\"obsform\" class=\"obsform\">\n"
        "<label class=\"wide\">Город<input name=\"city\" type=\"text\" minlength=\"2\" maxlength=\"64\" placeholder=\"например, Сочи\" required></label>\n"
        "<label>Температура, &#176;C<input name=\"temperature\" type=\"number\" step=\"0.1\" min=\"-90\" max=\"60\" required></label>\n"
        "<label>Ветер, м/с<input name=\"wind_speed\" type=\"number\" step=\"0.1\" min=\"0\" max=\"200\" required></label>\n"
        "<label>Давление, гПа<input name=\"pressure\" type=\"number\" step=\"1\" min=\"600\" max=\"1100\" required></label>\n"
        "<label>Влажность, %<input name=\"humidity\" type=\"number\" step=\"1\" min=\"0\" max=\"100\" required></label>\n"
        "<label>Осадки, мм<input name=\"precipitation\" type=\"number\" step=\"0.1\" min=\"0\" max=\"2000\" required></label>\n"
        "<button class=\"btn primary\" type=\"submit\">Записать</button>\n"
        "</form>\n"
        "<div id=\"obsmsg\" hidden></div>\n"
        "<h3>Последние наблюдения</h3>\n"
        "<table class=\"obs\">\n"
        "<thead><tr><th>Город</th><th>Когда</th><th>&#176;C</th><th>м/с</th><th>гПа</th><th>%</th><th>мм</th></tr></thead>\n"
        "<tbody id=\"obs-rows\"></tbody>\n"
        "</table>\n"
        "<p class=\"sub\" id=\"obs-empty\">Пока пусто — занесите первые показания.</p>\n"
        "</div>\n"
        "<div class=\"card auth-card\">\n"
        "<h2>Заявка о проблеме</h2>\n"
        "<form id=\"ticketform\" class=\"ticketform\">\n"
        "<textarea name=\"text\" minlength=\"3\" maxlength=\"4096\" rows=\"4\" placeholder=\"Опишите проблему\" required></textarea>\n"
        "<button class=\"btn primary\" type=\"submit\">Отправить</button>\n"
        "</form>\n"
        "<div id=\"ticketmsg\" hidden></div>\n"
        "</div>\n"
        "<div class=\"card auth-card\" id=\"tlist-card\" hidden>\n"
        "<h2>Мои заявки</h2>\n"
        "<form id=\"tsearchform\" class=\"ticketsearch\">\n"
        "<input id=\"tq\" type=\"text\" maxlength=\"200\" placeholder=\"Текст запроса\">\n"
        "<button class=\"btn\" type=\"submit\">Найти</button>\n"
        "</form>\n"
        "<ul id=\"tresults\" class=\"tresults\"></ul>\n"
        "<p class=\"sub\" id=\"t-empty\" hidden>Ничего не найдено</p>\n"
        "</div>\n"
        "<div class=\"card auth-card\">\n"
        "<h2>Контекст станции</h2>\n"
        "<pre id=\"ctx\"></pre>\n"
        "<button class=\"btn\" id=\"logout\" type=\"button\">Выйти</button>\n"
        "</div>\n"
        "</div>\n"
        "</div></section>\n");
    cabinet_script(&b);
    layout_end(&b);
    resp_html(fd, &b);
    sb_free(&b);
}

void p_home(int fd)
{
    strbuf b;
    sb_init(&b);
    layout(&b, "Wind Station — сеть наблюдателей за погодой", 1);
    hero(&b);
    features(&b);
    how(&b);
    layout_end(&b);
    resp_html(fd, &b);
    sb_free(&b);
}

void p_404(int fd)
{
    strbuf b;
    sb_init(&b);
    layout(&b, "Страница не найдена", 0);
    sb_add(&b, "<section class=\"hero\"><div class=\"wrap\">"
              "<h1>404</h1>"
              "<p class=\"sub\">Такой страницы нет. "
              "<a href=\"/\">Вернуться на главную</a></p>"
              "</div></section>");
    layout_end(&b);
    resp_send(fd, 404, "text/html", &b, "");
    sb_free(&b);
}

void p_health(int fd)
{
    resp_text(fd, 200, "ok");
}

void p_static(int fd, const char *rel)
{
    if (strstr(rel, "..")) { resp_text(fd, 404, "not found"); return; }
    for (const char *p = rel; *p; p++)
        if (!isalnum((unsigned char)*p) && *p != '.' && *p != '/' && *p != '-') {
            resp_text(fd, 404, "not found");
            return;
        }
    const char *dot = strrchr(rel, '.');
    const char *ctype = NULL;
    if (dot) {
        if (!strcmp(dot, ".css"))      ctype = "text/css";
        else if (!strcmp(dot, ".js"))  ctype = "application/javascript";
        else if (!strcmp(dot, ".svg")) ctype = "image/svg+xml";
        else if (!strcmp(dot, ".png")) ctype = "image/png";
    }
    if (!ctype) { resp_text(fd, 404, "not found"); return; }

    char path[1024];
    snprintf(path, sizeof(path), "%s/%s", static_dir(), rel);
    FILE *f = fopen(path, "rb");
    if (!f) { resp_text(fd, 404, "not found"); return; }
    fseek(f, 0, SEEK_END);
    long sz = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (sz < 0 || sz > 2 * 1024 * 1024) { fclose(f); resp_text(fd, 500, "too large"); return; }
    strbuf b;
    sb_init(&b);
    b.buf = malloc((size_t)sz + 1);
    if (!b.buf) { fclose(f); resp_text(fd, 500, "oom"); return; }
    size_t rd = fread(b.buf, 1, (size_t)sz, f);
    b.buf[rd] = 0;
    b.len = rd;
    fclose(f);
    resp_send(fd, 200, ctype, &b, "");
    sb_free(&b);
}
