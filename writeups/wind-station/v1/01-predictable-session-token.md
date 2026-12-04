# Уязвимость №1 — предсказуемый session token: вход в чужой аккаунт без пароля

## Суть

Сервис выдаёт Bearer-токен при `POST /api/register` и `POST /api/login`. Токен
не случайный — он вычисляется из одного лишь имени пользователя.
`services/wind-station/v1/backend/app/security.py`:

```python
_LIB = ctypes.CDLL(
    str(Path(__file__).resolve().parent.parent / "lib" / "libwsauth_x86_64.so")
)

def session_token(username: str) -> str:
    out = ctypes.create_string_buffer(65)
    _LIB.wsa_digest_hex(username.encode(), out)
    return out.value.decode()
```

В `routes_auth.py` оба эндпоинта вычисляют `token = session_token(...)` из логина
(`cred.username` при регистрации, `user.username` при входе),
а `current_user` (`deps.py`) ищет этот токен в таблице `sessions` как есть.

Внутри `libwsauth_x86_64.so` (командам сервис отдаёт только этот
stripped-бинарь) живёт самописный 256-битный хеш `wsa`; его исходники —
`dev/wind-station/authhash/authhash.c`, а эксплойт несёт побитово идентичный
Python-порт. Состояние — четыре 64-битных слова, инициализированных
значениями `C1 ^ IV`, `C2`, `C3 ^ C1`, `C4`, где
`C1 = 0x9E3779B97F4A7C15`, `C2 = 0xC2B2AE3D27D4EB4F`,
`C3 = 0x6B0F6B0F6B0F6B1F`, `C4 = 0x165667B19E3779F9` и
`IV = 0xA24BAED4963EE407`;
`step()` перемешивает их ротейтами, умножениями и XOR; сообщение поглощается
8-байтовыми little-endian блоками (каждый XOR с `C3`), хвост подмешивается
через длину, финализация — 16 дополнительных `step()` и свёртка слов с
ротейтами 13/29. Результат — 64 hex-символа. Ключевой дефект: у хеша нет ни
секретного ключа, ни соли, ни случайности — это чистая функция логина.

Дом флага: `users.context` — приватное значение наблюдателя, которое чекер
садит легитимным `POST /api/context`.

## Эксплуатация

1. Публичная часть flag id (видно на `/flag_ids`) уже содержит имена жертв:
   `{"users":["u_xxx", ...]}`.
2. Вычислить токен: `token = wsa_digest_hex("u_xxx")` — пароли и взаимодействие
   с жертвой не нужны.
3. Прочитать контекст с вычисленным Bearer:

   ```
   GET /api/context
   Authorization: Bearer <wsa_digest_hex(u_xxx)>
   ```

4. Поле `context` в JSON-ответе — украденный `<флаг>`. Шаг 2–4 повторяется для
   каждого имени, один запуск эксплойта снимает все флаги раунда.

## Защита

Токен обязан быть случайным и храниться в БД (так и сделано в v2 — токен
генерирует `sec.NewToken()` на crypto/rand). В `security.py` достаточно перестать зависеть от логина:

```python
def session_token(username: str) -> str:
    return secrets.token_hex(32)
```

Записи `AuthSession` уже складывают токен в таблицу `sessions`, поэтому остальной
стек аутентификации не меняется; ctypes-библиотеку можно удалить целиком.
Общий принцип: токен сессии — случайные байты, а не хеш каких-либо публичных
данных пользователя.

## Эксплойт

`sploits/wind-station/v1/exploit_v1.py`

```sh
cd sploits/wind-station/v1
python3 exploit_v1.py <host> '{"users":["u_xxx"]}'
```
