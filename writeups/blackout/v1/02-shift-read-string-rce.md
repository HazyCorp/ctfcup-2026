# Уязвимость №2 — `shift.summary`: RCE через `read-string` в параметрах оборудования

При создании и обновлении оборудования строковые значения карты `parameters`
разворачиваются ридером Clojure через `read-string`:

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


## Эксплуатация

1. Атакующий регистрирует организацию, добавляет район.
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
`*read-eval*` с `false` либо не разворачивать строковые значения параметров:

```clojure
(require '[clojure.edn :as edn])
...
(let [parsed (edn/read-string value)] ...)
```

Чекер продолжает создавать оборудование с числовым `voltage_kv` и читать его.

## Проверка

```sh
cd sploits/blackout/v1
python3 test_exploit_2.py <host>
```
