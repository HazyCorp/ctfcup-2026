# Уязвимость №3 — `switching.condition`: гонка при согласовании программы переключений

Согласование программы (`approve!`) загружает программу по публичному
идентификатору без предиката организации и без блокировки строки:

```clojure
;; switching/approve!
(let [row (db/execute-one! tx ["SELECT * FROM switching_programs WHERE id=?" (d/uuid id)])]
  ...)
```

Проверка версии и состояния читает эту строку, а финальный `UPDATE … WHERE id=?`
пишет в неё же безусловно:

```clojure
["UPDATE switching_programs SET status='approved',approved_version=version,approved_by=?,approved_at=now(),updated_at=now() WHERE id=? RETURNING *"
 (:user-id member) (:id row)]
```

`RETURNING *` возвращает согласовавшему полную строку, включая колонку `steps`,
где в `steps[0].condition` хранится флаг. Для чужой организации событие аудита
пишется с `district_id = NULL`, чтобы не задеть составной внешний ключ
`(organization_id, district_id)`.

## Эксплуатация

1. Атакующий регистрирует организацию и получает роль `senior_dispatcher`.
2. Из `flag_id` берёт UUID программы переключений жертвы.
3. Согласует чужую программу:

   ```
   POST /api/switching/{id}/approve
   {"version": 1}
   ```

4. Ответ возвращает полную программу — `steps[0].condition` содержит флаг.

Уязвимость только читает: согласование меняет статус черновика жертвы, но не
удаляет и не перезаписывает сам флаг в `steps[0].condition`.

## Защита

Загружать программу в области организации и с блокировкой строки:

```clojure
(let [row (d/entity! tx member "switching_programs" id true)]
  ...)
```

Чекер согласует собственную программу и остаётся `101`.
