# Уязвимость №1 — `users.context`: утечка чужого контекста через `windstation://context/<username>` в markdown-превью

## Суть

Редактор заявок умеет серверное markdown-превью: `POST /api/tickets/preview`
(`previewTicket` в `cmd/api/tickets.go`) рендерит текст заявки на бэкенде.
Ссылки с кастомной схемой `windstation://` не выводятся как `<a href>`, а
разрешаются сервером и подставляются в HTML значением ресурса
(`internal/markdown/markdown.go`):

```go
case strings.HasPrefix(lower, "windstation://"):
    if resolve != nil {
        if value, ok := resolve(rawURL); ok {
            return "<span class=\"ws-ref\">" + html.EscapeString(value) + "</span>"
        }
    }
```

Разрешением занимается `MakeResolver` (`internal/markdown/resolve.go`).
Хост `self` — легитимная фича: он возвращает контекст самого автора. А вот
хост `context` берёт имя пользователя из пути и передаёт его в `lookup`
без какой-либо проверки принадлежности:

```go
case "context":
    name := strings.Trim(u.Path, "/")
    if name == "" || len(name) > 64 {
        return "", false
    }
    return lookup(name)
```

`lookup` — это `a.lookupContext` (`cmd/api/context.go`), который читает
`users.context` по `WHERE username = ?`. Именно в эту колонку чекер сажает
флаг: `put` регистрирует жертву и пишет флаг через легитимный
`POST /api/context`. `GET /api/context` требует токен жертвы, а превью
отдаёт контекст любому зарегистрированному наблюдателю.

## Эксплуатация

1. Атакующий регистрирует собственного наблюдателя:
   `POST /api/register` `{"username": ..., "password": ...}` — в ответе
   Bearer-токен.
2. Из публичного flag id берёт имена жертв: `{"users":["u_xxx", ...]}`.
3. Для каждой жертвы отправляет превью со ссылкой на её контекст:

   ```
   POST /api/tickets/preview
   Authorization: Bearer <токен атакующего>

   {"markdown": "[ctx](windstation://context/u_xxx)"}
   ```

4. В поле `html` ответа приходит контекст жертвы, встроенный в разметку:

   ```html
   <p><span class="ws-ref">&lt;флаг&gt;</span></p>
   ```

Один запрос — один флаг жертвы. Уязвимость только читает: ничего не
удаляется и не перезаписывается. Разрешение `windstation://self` использует
чекер в `check`, поэтому полностью выкидывать схему из кода нельзя — иначе
сервис перестанет набирать очки.

## Защита

Убрать хост `context` из резолвера, оставив `self` (свой контекст и так уже
доступен через `GET /api/context`). Если хочется сохранить маршрут, добавить
сравнение с автором — `username` лежит рядом в замыкании `MakeResolver`:

```go
case "context":
    name := strings.Trim(u.Path, "/")
    if name == "" || len(name) > 64 || name != username {
        return "", false
    }
    return lookup(name)
```

## Эксплойт

`sploits/wind-station/v2/exploit_v1.py`:

```sh
python3 sploits/wind-station/v2/exploit_v1.py <host> '{"users":["u_xxx"]}'
```
