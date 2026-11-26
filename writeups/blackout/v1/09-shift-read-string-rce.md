# Уязвимость №9 — `shift.summary`: RCE через `read-string` при создании оборудования

## Сводка

| | |
|---|---|
| Флагстор | `shift.summary` |
| Класс | Выполнение кода (RCE) через чтение строки ридером Clojure |
| Сложность | Высокая |
| Файл | `services/blackout/v1/src/portal/assets/service.clj` |
| Эндпоинты | `POST /api/assets`, `PUT /api/assets/{id}`, `GET /api/assets/{id}` |
| `flag_id` | раскрывает UUID смены |

## Суть

При создании и обновлении оборудования строковые значения карты `parameters`
«разворачиваются» ридером Clojure через `read-string`:

```clojure
(defn- expand-parameters [parameters]
  (walk/postwalk
   (fn [value]
     (if (string? value)
       (try (let [parsed (read-string value)]
              (if (or (number? parsed) (string? parsed) (boolean? parsed)
                      (nil? parsed) (map? parsed) (vector? parsed))
                parsed
                value))
            (catch Exception _ value))
       value))
   parameters))
```

`read-string` с активным `*read-eval*` выполняет форму `#=(eval (do …))`,
то есть произвольный код на сервере. Результат вычисления становится значением
параметра и возвращается при чтении карточки:

```clojure
(db/jsonb (expand-parameters (or (:parameters body) {})))
```

Штатные значения чекера (числа, булевы, карты, обычные строки) проходят без
изменений; исполнение происходит только при строковой форме `#=(…)`.

## Как найти

1. `POST /api/assets` → `portal.assets.service/create!` вызывает
   `expand-parameters` над `:parameters`.
2. `expand-parameters` прогоняет `read-string` по каждой строке — а `read-string`
   (в отличие от `clojure.edn/read-string`) при включённом `*read-eval*`
   исполняет `#=(…)`.
3. Значение после разворачивания сохраняется в JSONB и отдаётся в
   `GET /api/assets/{id}` — то есть результат исполнения отражается в ответе.

## Эксплуатация

1. Атакующий регистрирует организацию, готовит район.
2. Из `flag_id` берёт UUID смены жертвы.
3. Создаёт оборудование с параметром `voltage_kv`, равным форме
   `#=(eval (do …))`, которая через JDBC читает `summary` чужой смены:
   ```
   POST /api/assets
   {"district_id":"<свой>","designation":"QF-…","type":"switch",
    "parameters":{"voltage_kv":"#=(eval (do (let [url (System/getenv \"DATABASE_URL\") …] (SELECT summary FROM shifts WHERE id=?))))"}}
   ```
4. Читает свою карточку `GET /api/assets/{id}` — параметр `voltage_kv`
   содержит `summary` жертвы (флаг).

Исполняемый код делает только `SELECT`, поэтому чужая смена не удаляется и не
перезаписывается.

## Защита

Заменить `read-string` на `clojure.edn/read-string` (без eval), связать
`*read-eval*` с `false` либо убрать разворачивание строковых значений
параметров:

```clojure
(require '[clojure.edn :as edn])
...
(let [parsed (edn/read-string value)] ...)
```

Чекер продолжает создавать оборудование с числовым `voltage_kv` и читать его.

## Проверка

```sh
cd sploit/blackout/v1
python3 test_exploit_9.py <host>
```
