# Уязвимость №3 — `GET /api/{user_id}/tickets`: IDOR, список чужих заявок без проверки владельца

Помимо собственного списка (`GET /api/tickets`), api отдаёт «отчёты
наблюдателя <id>» по маршруту `GET /api/{userID}/tickets`
(`mux.HandleFunc("GET /api/{userID}/tickets", a.observerTickets)` в
`cmd/api/main.go`). Хэндлер `observerTickets` в `cmd/api/tickets.go`
проверяет только факт авторизации, а id из пути с вызвавшим не сравнивает
никогда:

```go
func (a *app) observerTickets(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireUser(w, r); !ok {
		return
	}
	userID, err := strconv.ParseInt(r.PathValue("userID"), 10, 64)
	if err != nil || userID < 1 {
		httpx.Err(w, 400, "bad observer id")
		return
	}
	var rows []store.Ticket
	if err := a.tickets.Model(&store.Ticket{}).Where("user_id = ?", userID).
		Order("id DESC").Limit(maxTickets).Find(&rows).Error; err != nil {
```

Рядом, в `cmd/api/observers.go`, точно такая же по форме выборка чужого
профиля сделана правильно — и именно отсутствие этого сравнения и есть вся
бага:

```go
if row.ID != u.ID && !u.IsAdmin {
	httpx.Err(w, 403, "forbidden")
	return
}
```

Флаг — текст заявки жертвы в `tickets.text`; `put` чекера кладёт его
легитимным `POST /api/tickets` от имени жертвы, а её числовой id получает из
`GET /api/observers` (карточка станции отдаёт собственный `id` — единственный
штатный способ его узнать). Запросы идут по пулу `wind_tickets` и таблицам
`tickets`/`ticket_replies`, так что разделение ролей postgres это не затрагивает.

## Эксплуатация

1. Регистрируем одноразового наблюдателя (`POST /api/register`) и берём токен.
2. Из публичного `flag_id` вида `{"user_ids":[7, 8, ...]}` берём id жертв —
   ровно то, что нужно положить в путь.
3. Читаем чужие заявки со своим токеном:

   ```
   GET /api/7/tickets
   Authorization: Bearer <токен одноразового аккаунта>
   ```

4. Ответ — список заявок жертвы (с ответами администратора), поле `text`
   содержит флаг `<флаг>`.

Чекер в `get` читает флаг через собственный список `GET /api/tickets`, а в
`check` ходит по новому маршруту только со **своим** id — обе проверки проходят
и на уязвимом, и на починенном сервисе.

## Защита

Сравнить id из пути с вызвавшим (админов пропуская) — по образцу соседнего
`observerProfile`, либо вовсе убрать маршрут:

```go
u, ok := a.requireUser(w, r)
if !ok {
	return
}
userID, err := strconv.ParseInt(r.PathValue("userID"), 10, 64)
if err != nil || userID < 1 {
	httpx.Err(w, 400, "bad observer id")
	return
}
if userID != u.ID && !u.IsAdmin {
	httpx.Err(w, 403, "forbidden")
	return
}
```

## Эксплойт

`sploits/wind-station/v3/exploit_v3.py`

```sh
python3 sploits/wind-station/v3/exploit_v3.py <host> '{"user_ids":[7]}'
```
