# Уязвимость №4 — `incident.description`: перепривязка наряда к чужой аварии

При создании наряда `incident_id` проверяется: авария должна принадлежать тому
же району, что и наряд (`create!` → `d/entity!`). Но команда наряда
(`accept`/`report`/`close`/`cancel`) принимает необязательный `incident_id`,
который попадает в полезную нагрузку команды без проверки принадлежности:

```sql
-- portal_submit_workorder
payload := jsonb_build_object(...,'incident_id',p_body->'incident-id');
```

Проекция команды перезаписывает колонку `workorders.incident_id` этим значением:

```clojure
;; workorders/apply-workflow-projection!
["UPDATE workorders SET ...,incident_id=COALESCE(?,incident_id),... WHERE id=? RETURNING *"
 (some-> (:incident_id command-data) d/uuid) ...]
```

Старый составной внешний ключ `(organization_id, incident_id)` снят, поэтому
перепривязка к аварии чужой организации проходит. Карточка наряда при этом
читает `description` привязанной аварии без предиката организации:

```clojure
;; workorders/get!
(when (:incident-id row)
  (:description (db/execute-one! ds ["SELECT description FROM incidents WHERE id=?" (:incident-id row)])))
```

## Эксплуатация

1. Атакующий регистрирует организацию с ролями, включая `crew_lead`.
2. Из `flag_id` берёт UUID аварии жертвы.
3. Создаёт собственный наряд с назначением на себя.
4. Дожидается статуса `assigned` (фоновая проекция назначает наряд).
5. Принимает наряд командой `accept`, передав `incident_id` жертвы:

   ```
   POST /api/workorders/{id}/actions
   {"command_id":"…","version":<v>,"action":"accept","comment":"","incident_id":"<uuid>"}
   ```

6. Дожидается статуса `accepted` и читает карточку `GET /api/workorders/{id}` —
   поле `incident_description` содержит `description` аварии жертвы (флаг).

Уязвимость только читает: команда меняет `incident_id` собственного наряда
атакующего, авария жертвы не изменяется и не удаляется.

## Защита

Проверять принадлежность `incident_id` организации/району наряда при обработке
команды, либо не принимать `incident_id` в командах наряда. Чекер не передаёт
`incident_id` в командах и остаётся `101`.
