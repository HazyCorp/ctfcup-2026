# Уязвимость №1 — `file.content`: коллизия ключа S3-объекта и пропущенная сверка SHA-256

Вложение хранится в S3-совместимом хранилище (Garage). Ключ объекта
(`object_key`) при загрузке — это UUID строки `files`, без префикса организации:

```clojure
;; store-upload! — INSERT в files
size sha256 (str id) (:user-id member) attempt
;;                        ^^^^^^^  object_key = (str id)
```

При скачивании ключ объекта вычисляется заново: если имя файла (`filename`)
само является валидным UUID, то в качестве ключа берётся именно оно, а не
`object_key`:

```clojure
;; download!
(.key (or (try (str (UUID/fromString (:filename row)))
               (catch IllegalArgumentException _ nil))
          (:object-key row)))
```

`verified-content` при расшифровке проверяет только длину тела и GCM-тег, но
не сверяет SHA-256 расшифрованного содержимого со строкой `files.sha256`:

```clojure
(defn- verified-content [^SecretKeySpec key row ^InputStream input]
  (let [size (:size-bytes row)]
    ...
    (let [plaintext (.doFinal cipher wire 12 (- (alength wire) 12))]
      (when-not (= size (alength plaintext))
        (throw (IOException. "Attachment length mismatch")))
      (ByteArrayInputStream. plaintext))))
```

Всё вместе даёт утечку: атакующий загружает вложение с именем, равным UUID
чужого файла. Его собственный `object_key` (UUID его строки) ни с кем не
пересекается, но при скачивании ключ резолвится из имени и указывает на объект
жертвы. Ключ шифрования вложений общий на весь сервис, поэтому чужой объект
успешно расшифровывается, а отсутствие сверки SHA-256 не позволяет заметить
подмену.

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

4. Читает свой файл `GET /api/files/{id}/content`. Ключ резолвится из имени →
   объект жертвы, расшифровывается общим ключом, сверка SHA-256 отсутствует →
   в ответе тело жертвы с флагом.

Уязвимость только читает чужие данные: загруженное тело пишется под
собственным `object_key`, объект жертвы не удаляется и не перезаписывается.

## Защита

Разрешать ключ объекта только из `object_key` (не из имени файла) и сверять
SHA-256 и размер расшифрованного тела со строкой:

```clojure
;; загрузка — с префиксом организации
size sha256 (str organization-id "/" id) (:user-id member) attempt

;; скачивание — только из object_key
(.key (:object-key row))

;; verified-content — сверять SHA-256 и размер
(when-not (and (= size (alength plaintext))
               (MessageDigest/isEqual
                 (.parseHex (HexFormat/of) ^String (:sha256 row))
                 (.digest (MessageDigest/getInstance "SHA-256") plaintext)))
  (throw (IOException. "Attachment digest mismatch")))
```

Чекер при этом продолжает загружать и скачивать собственные вложения.

## Проверка

```sh
cd sploits/blackout/v2
python3 test_exploit_1.py <host>
```
