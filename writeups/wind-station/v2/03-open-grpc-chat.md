# Уязвимость №3 — чат: gRPC на `tcp/8083` опубликован наружу и не проверяет метаданные

## Суть

Чат-сервис (`cmd/chat/main.go`) хранит комнаты и сообщения в MongoDB и
поднимает два интерфейса: HTTP/WS на внутреннем 8080 (куда web-проксирует
`/api/chat/ws`) и gRPC-сервис `windstation.chat.v1.ChatService` на 8083.
gRPC-сервер создаётся без единого интерцептора:

```go
lis, err := net.Listen("tcp", fmt.Sprintf("0.0.0.0:%d", cfg.GRPCPort))
...
grpcServer := grpc.NewServer()
chatpb.RegisterChatServiceServer(grpcServer, svc)
```

Вся аутентификация и авторизация чата живёт в api (`cmd/api/chat.go`),
который ходит в чат по `WS_CHAT_GRPC` (`wind-station-chat:8083`). Сам же
gRPC-сервис (`internal/chatsrv/grpcsvc.go`) не смотрит ни на какие
метаданные: `SendMessage`, `ListMessages`, `GetRoom`, `ListRooms` безоговорочно
доверяют вызывающему — room из запроса уходит прямо в Mongo.

И при этом порт опубликован с хоста в `docker-compose.yml`:

```yaml
  wind-station-chat:
    ...
    ports:
      - "8083:8083"
```

Самому сервису эта публикация не нужна: api достанет чат по compose-сети.
Итог — любой, кто дотянется до 8083, читает переписку любой комнаты. Флаг
чекер сажает в текст сообщения жертвы легитимным `POST /api/chat/message`,
а id комнат приходят в публичном flag id как `{"rooms":[...]}`.

## Эксплуатация

Библиотек grpc/grpcurl не требуется: эксплойт
(`sploits/wind-station/v2/exploit_v3.py`) говорит HTTP/2 в cleartext (h2c)
голым сокетом из stdlib:

1. TCP-соединение с `<host>:8083`, префикс соединения
   `PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n`, затем пустой кадр `SETTINGS` и
   `WINDOW_UPDATE` с инкрементом окна `0x7FFFFFFF`.
2. Кадр `HEADERS` (stream 1) — literal HPACK без динамической таблицы
   и без Хаффмана:

   ```
   :method      POST
   :scheme      http
   :path        /windstation.chat.v1.ChatService/ListMessages
   :authority   <host>:8083
   content-type application/grpc
   te           trailers
   ```

3. Кадр `DATA` с gRPC-фреймом: байт флага сжатия `0x00`, 4-байтная длина,
   protobuf-тело. В `ListMessagesRequest` поле `room` — номер 1, wire type 2,
   то есть буквально `0x0A <len> <room>`.
4. Ответ читается покадрово: из `DATA` срезается 5-байтный заголовок gRPC,
   `ListMessagesReply.messages` — поле 1, `ChatMessage.text` — поле 4;
   текст обходится регуляркой по флагу `<флаг>`.

Ни на одном шаге сервер не запросил учётных данных. Более того, вызовом
`ListRooms` можно перечислить все комнаты сервиса вообще без flag id —
публичный flag id нужен эксплойту только для точечной кражи на этапе зачёта.

## Защита

Самый простой фикс — убрать публикацию порта из `docker-compose.yml`
(строку `ports:` у сервиса чата): api и чат в одной compose-сети, сервис
продолжает работать, чекер скорит как раньше.

Но прокси-порт не заменяет проверку на самом сервисе: корректный фикс —
unary-интерцептор с внутренним секретом. Тот же принцип уже используется в
HTTP-части чата (`X-Wind-Station-Internal`, секрет из `WS_INTERNAL_SECRET`
или его `_FILE`-варианта):

```go
func internalAuth(secret string) grpc.UnaryServerInterceptor {
    return func(ctx context.Context, req any, info *grpc.UnaryServerInfo,
        h grpc.UnaryHandler) (any, error) {
        md, _ := metadata.FromIncomingContext(ctx)
        if len(md.Get("x-wind-internal")) != 1 || md.Get("x-wind-internal")[0] != secret {
            return nil, status.Error(codes.Unauthenticated, "internal only")
        }
        return h(ctx, req)
    }
}

grpcServer := grpc.NewServer(grpc.UnaryInterceptor(internalAuth(cfg.InternalSecret)))
```

Клиентская сторона api должна передавать тот же заголовок через
`grpc.WithPerRPCCredentials`. `check`/`put`/`get` чекера идут только через
игровой порт 8080 и продолжают отдавать 101 на обеих сборках — слепым после фикса
остаётся только прямой вызов на 8083.

## Эксплойт

`sploits/wind-station/v2/exploit_v3.py`:

```sh
python3 sploits/wind-station/v2/exploit_v3.py <host> '{"rooms":["r_xxx"]}'
```
