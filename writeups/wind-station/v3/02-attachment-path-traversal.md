# Уязвимость №2 — `GET /api/chat/attachments`: path traversal при скачивании вложения

Вложения чата лежат на диске api под `WS_ATTACHMENTS_DIR`
(`cmd/api/attachments.go`). Загрузка `POST /api/chat/attachments` пишет файл
в `outbox/<сгенерированное имя>` (по умолчанию) или, при `kind=archive`, в
`archive/<сгенерированное имя>`, добавляя сверху случайную receipt-строку; receipt выдаётся
один раз. У архива **нет обычного эндпоинта чтения** — единственный штатный
путь обратно — `GET /api/chat/attachments/receipt`, и он обработан правильно:

```go
data, err := a.readAttachment(attachArchive, filepath.Base(name))
...
head, body, found := strings.Cut(string(data), "\n")
if !found || !sec.Equal(head, receipt) {
	httpx.Err(w, 403, "bad receipt")
```

А вот обычное скачивание, которым пользуется UI чата, имя не санитизирует —
валидируются только длина и отсутствие NUL, после чего `name` уходит прямиком
в `filepath.Join`:

```go
name := r.URL.Query().Get("name")
if len(name) < 1 || len(name) > attachMaxName || strings.ContainsRune(name, 0) {
	httpx.Err(w, 400, "bad name")
	return
}
data, err := a.readAttachment(attachOutboxDir, name)
```

`attachmentPath` собирает путь конкатенацией
(`filepath.Join(dir, "outbox", name)`), поэтому `../archive/<имя>` поднимается
на уровень вверх и читает архивную копию — ровно то место, где лежит флаг
(`put` чекера загружает флаг как `kind=archive`), и куда через любой публичный
эндпоинт иначе не попасть.

## Эксплуатация

1. Регистрируем одноразового наблюдателя (`POST /api/register`) и берём токен
   — для скачивания нужен любой авторизованный пользователь.
2. Из публичного `flag_id` вида `{"names":["f_xxx.bin", ...]}` берём имена
   архивных вложений. Выбирать их нельзя (генерируются сервером), но имя —
   единственное, что нужно payload'у.
3. Скачиваем с traversal, слэши можно URL-кодировать (`%2F` декодируется ещё
   до `Query().Get`):

   ```
   GET /api/chat/attachments?name=..%2Farchive%2Ff_xxx.bin
   Authorization: Bearer <токен>
   ```

4. В ответе приходит содержимое архивного файла: первая строка — receipt
   жертвы, далее оригинальные байты, то есть флаг `<флаг>`.

Чекер в `put`/`get` передаёт эндпоинту receipt только «голые» сгенерированные
имена, поэтому на починенном сервисе скоринг не ломается.

## Защита

Свести имя к последнему элементу пути — так же, как это делает соседний
receipt-хэндлер (или отклонять разделители и `..` до `Join`):

```go
data, err := a.readAttachment(attachOutboxDir, filepath.Base(name))
```

## Эксплойт

`sploits/wind-station/v3/exploit_v2.py`

```sh
python3 sploits/wind-station/v3/exploit_v2.py <host> '{"names":["f_xxx.bin"]}'
```
