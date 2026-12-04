# WATERCHIP v3 checker

Gornilo-чекер для сервиса WATERCHIP v3. Флаг — аварийный ключ восстановления
(`recoveryKey`) водяного чипа.

## Установка

```bash
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

## Использование

```bash
.venv/bin/python checker.py info
.venv/bin/python checker.py check <host>
.venv/bin/python checker.py put <host> <flag_id> <flag> <vuln_id>
.venv/bin/python checker.py get <host> <flag_id> <flag> <vuln_id>
```

Сервис слушает порт 8080; `host` можно передавать как `host:port` для
локальной отладки.

## Что проверяется

- `check`: полный легитимный сценарий — health, регистрация двух операторов,
  login, станция, чип, выбор совместимой прошивки из справочника, назначение
  прошивки, install/activate, список чипов, summary/technical чужого чипа без
  `recoveryKey`, собственный maintenance view, изменение settlement,
  диагностика с детерминированным результатом, история отчётов, автоматический
  инцидент, acknowledge/resolve, logout. Негативные сценарии: anonymous 401,
  неверный пароль 401, несовместимая прошивка 409, активация без установки
  409, изменение чужой станции 404.
  Сценарий v2: отправка показаний телеметрии, история и порядок,
  фильтр `from/to` (включая отклонение перевёрнутого диапазона), безопасный
  поиск по комментарию и изоляция чужих показаний, `GET /api/chips/{id}/status`
  с детерминированным evaluation, создание регионального отчёта, список и
  полный отчёт, недоступность чужого отчёта (404), чужой maintenance view
  закрыт (404).
  Сценарий v3: создание calibration-профиля из заранее скомпилированного
  безопасного класса (`resources/BenignPurificationRule.class`), поиск в
  списке, evaluate для собственного чипа с телеметрией (`turbidity=8.4`) и
  для чипа без телеметрии (нейтральные значения), evaluate чужого чипа по
  публичному serial, список отчётов и чтение отчёта по id, недоступность
  чужого профиля и отчёта (404), удаление профиля вместе с отчётами.
- `put`: регистрирует случайного оператора, создаёт активированный чип с
  флагом в `recoveryKey`, возвращает public locator
  `{"operator", "chip_id", "serial"}` и private state
  `{"callsign", "password", "chip_id", "serial"}`.
- `get`: входит под сохранённым оператором и сверяет `recoveryKey` в
  maintenance view. Пропажа чипа или флага — CORRUPT, нарушение контракта —
  MUMBLE, сетевая недоступность — DOWN.

Флаг, пароль, session token и bytecode никогда не выводятся в публичные
сообщения.
