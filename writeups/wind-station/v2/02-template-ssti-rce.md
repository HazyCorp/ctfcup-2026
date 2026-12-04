# Уязвимость №2 — шаблоны рассылок: SSTI в `text/template` с `run`/`read`/`env` → RCE в контейнере api

## Суть

«Шаблоны рассылок» рендерятся на сервере: `POST /api/templates/preview`
(`previewTemplate` в `cmd/api/templates.go`) берёт поле `template` из тела
(1..4096 символов) и гонит его в `alerttpl.Preview` — это Go
`text/template` с FuncMap «диагностических функций для авторов шаблонов»
(`internal/alerttpl/tpl.go`):

```go
var funcMap = template.FuncMap{
    "run": func(command string) string {
        out, _ := exec.Command("sh", "-c", command).CombinedOutput()
        return string(out)
    },
    "read": func(path string) string {
        data, _ := os.ReadFile(path)
        return string(data)
    },
    "env": os.Getenv,
    ...
}
```

`run` — произвольное выполнение команд в контейнере api, `read` — чтение
произвольных файлов, `env` — переменные окружения. Ограничитель вывода
(`maxOutput = 65536`) от этого не спасает.

Флаг здесь живёт не в БД, а в файле на диске. Чекер сажает его так:
`put` вызывает `POST /api/exports/<name>` (raw body = флаг), `exportPut`
(`cmd/api/exports.go`) кладёт файл в `WS_EXPORTS_DIR`
(`/var/lib/wind-station/exports`) с приклеенной спереди случайной 32-символьной
распиской, а расписка возвращается ровно один раз — в приватную часть
flag id. Штатный `GET /api/exports?name=&receipt=` без верной расписки
отвечает 404, то есть у флага-файла нет ни одной публичной точки чтения —
нужен произвольный `cat`, который даёт только SSTI.

## Эксплуатация

1. Атакующий регистрирует собственного наблюдателя (`POST /api/register`):
   превью требует Bearer-токен, но чей он — неважно.
2. Из публичного flag id берёт имена файлов флага: `{"names":["f_xxx", ...]}`.
3. Выполняет `cat` через шаблон:

   ```
   POST /api/templates/preview
   Authorization: Bearer <токен атакующего>

   {"template": "{{run \"cat /var/lib/wind-station/exports/f_xxx\"}}"}
   ```

4. В поле `text` ответа приходит содержимое файла (расписка + флаг);
   флаг `<флаг>` вытаскивается регуляркой.
5. Если путь неизвестен, цепочка разведывается тем же каналом —
   `{{read "/var/lib/wind-station/exports/f_xxx"}}` и
   `{{run "ls -la /var/lib/wind-station/exports 2>/dev/null || ls -la ./exports"}}`.

Через `env` можно дополнительно сливать окружение (`{{env "WS_DSN"}}` и
т.п.; сам внутренний секрет в env не лежит — он в файле
`/run/ws-secrets/internal-secret` и достаётся через `read`, а не `env`),
но флагов чекер в окружении не сажает.

## Защита

Выкинуть диагностические функции из FuncMap — шаблонам нужны только данные и
форматирование:

```go
var funcMap = template.FuncMap{
    "upper": strings.ToUpper,
    "lower": strings.ToLower,
    "round": func(v float64) float64 {
        return float64(int64(v*10+0.5)) / 10
    },
}
```

`Preview` при этом трогать не нужно: чекер в `check` рендерит только
`{{.City}}`, и после исправления сервис набирает очки как раньше. Поля
структуры `Data` (город, температура, скорость ветра, давление, влажность,
осадки) — единственное, что шаблон должен видеть.

## Эксплойт

`sploits/wind-station/v2/exploit_v2.py`:

```sh
python3 sploits/wind-station/v2/exploit_v2.py <host> '{"names":["f_xxx"]}'
```
