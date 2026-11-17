# Blackout V1 checker

Чекер Gornilo использует публичный HTTP API. INFO объявляет пять флагплейсов;
PUT и GET работают с выбранным местом, GET заново входит в аккаунт и проверяет
полный сохранённый текст. Сценарии в `scenarios/` входят в рабочий CHECK и Docker.

```sh
make setup
make info
make check HOST=http://localhost:8081
```

Сервис запускается отдельно. Порт по умолчанию — 8080. Можно передать полный URL или задать `CHECKER_PORT`. Код успешного вердикта Gornilo — 101.
