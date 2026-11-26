# Blackout v2 — райтапы уязвимостей

Уязвимости кросс-арендаторского чтения флагов в диспетчерском портале blackout v2.
Каждый райтап описывает одну уязвимость: суть, эксплуатацию и исправление.
Эксплойты лежат в `sploit/blackout/v2/`.

Флагсторы (checker `FLAGPLACES`): `asset.restrictions`, `incident.description`,
`switching.steps[0].condition`, `shift.summary`, `file.content`.

| # | Райтап | Класс | Флагстор | Эксплойт |
|---|--------|-------|----------|----------|
| 1 | [Гонка при трансляции инцидентов](incident-broadcast-race.md) | RACE / TOCTOU | `incident.description` | `exploit_incident_broadcast.py` |
| 2 | [Перепривязка инцидента в плане восстановления](restoration-plan-incident-link.md) | LOGIC | `incident.description` | `exploit_restoration_plan_incident.py` |
| 3 | [Confused deputy при чтении файла](file-content-confused-deputy.md) | ACL | `file.content` | `exploit_file_confused_deputy.py` |
| 4 | [SQL-инъекция в поиске по сменам](shift-summary-sqli.md) | INJ | `shift.summary` | `exploit_shift_sqli.py` |

Отсортированы по сложности эксплуатации, от самой тонкой к самой простой.
