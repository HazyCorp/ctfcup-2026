# Уязвимость №5 — `file.content`: коллизия ключа S3-объекта и пропущенная сверка SHA-256

## Сводка

| | |
|---|---|
| Флагстор | `file.content` |
| Класс | Криптографическая коллизия ключа объекта хранения + пропущенная проверка целостности |
| Сложность | Высокая |
| Файл | `services/blackout/v1/src/portal/files/service.clj` |
| Эндпоинты | `POST /api/files`, `GET /api/files/{id}/content` |
| `flag_id` | раскрывает UUID файла и организации |

## Суть

Вложение хранится в S3-совместимом хранилище (Garage). Ключ объекта
(`object_key`) при загрузке — это просто UUID строки `files`, без префикса
организации:

```clojure
;; store-upload! — INSERT в files
size sha256 (str id) (:user-id member) attempt
;;                        ^^^^^^^  object_key = (str id), нет organization-id
```

При скачивании ключ объекта вычисляется заново: если имя файла
(`filename`) само является валидным UUID, то в качестве ключа берётся именно
оно, а не `object_key`:

```clojure
;; download!
(.key (or (try (str (UUID/fromString (:filename row)))
               (catch IllegalArgumentException _ nil))
          (:object-key row)))
```

Наконец, `verified-content` при расшифровке проверяет только длину тела и
GCM-тег, но **не сверяет SHA-256 расшифрованного содержимого со строкой**:

```clojure
(defn- verified-content [^SecretKeySpec key row ^InputStream input]
  (let [size (:size-bytes row)]
    ...
    (let [plaintext (.doFinal cipher wire 12 (- (alength wire) 12))]
      ;; раньше здесь было сравнение SHA-256 (:sha256 row) с дайджестом plaintext
      (when-not (= size (alength plaintext))
        (throw (IOException. "Attachment length mismatch")))
      (ByteArrayInputStream. plaintext))))
```

Вместе эти три изменения дают утечку: атакующий загружает вложение с именем,
равным UUID чужого файла, — его собственный `object_key` (UUID его строки)
никого не пересекает, но при скачивании ключ резолвится из имени и указывает
на объект жертвы. Так как ключ шифрования вложений общий на весь сервис,
чужой объект успешно расшифровывается, а отсутствие сверки SHA-256 не
позволяет заметить подмену.

## Как найти

1. `POST /api/files` → `upload!` → `store-upload!`. Видно, что `object_key`
   пишется как `(str id)` — UUID строки, без разделения по организациям.
2. `GET /api/files/{id}/content` → `download!`. Ключ берётся из
   `(UUID/fromString (:filename row))`, то есть имя файла управляет тем, какой
   объект читается.
3. `verified-content` проверяет `size` и GCM-тег, но не `sha256` — хотя колонка
   `files.sha256` существует и в `download!` отдаётся в заголовке
   `X-Content-SHA256`.

## Эксплуатация

1. Атакующий регистрирует организацию, готовит район и оборудование.
2. Из публичного `flag_id` берёт UUID файла жертвы.
3. Загружает своё вложение `POST /api/files` с `X-File-Name`, равным UUID
   жертвы, и телом подходящего размера:
   ```
   POST /api/files?owner_type=asset&owner_id=<свой-asset>
   X-File-Name: <uuid-файла-жертвы>
   ```
   Запись идёт в собственную строку (`object_key = <свой-id>`), объект жертвы
   не перезаписывается.
4. Читает свой файл `GET /api/files/{id}/content`. Ключ резолвится из имени
   → объект жертвы, расшифровывается общим ключом, сверка SHA-256 не проходит
   (её нет) → в ответе тело жертвы с флагом.

Уязвимость только читает чужие данные: загруженное тело пишется под
собственным `object_key`, объект жертвы не удаляется и не перезаписывается.

## Защита

Вернуть ключ объекта к его строке и восстановить сверку целостности:

```clojure
;; загрузка — снова с префиксом организации
size sha256 (str organization-id "/" id) (:user-id member) attempt

;; скачивание — только из object_key
(.key (:object-key row))

;; verified-content — снова сверять SHA-256 и размер
(when-not (and (= size (alength plaintext))
               (MessageDigest/isEqual
                 (.parseHex (HexFormat/of) ^String (:sha256 row))
                 (.digest (MessageDigest/getInstance "SHA-256") plaintext)))
  (throw (IOException. "Attachment digest mismatch")))
```

Чекер при этом продолжает загружать и скачивать собственные вложения.

## Проверка

```sh
cd sploit/blackout/v1
python3 test_exploit_5.py <host>
```
