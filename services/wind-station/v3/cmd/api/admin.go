package main

import (
	"net/http"

	"windstation/internal/httpx"
)

func (a *app) adminObservations(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireAdmin(w, r); !ok {
		return
	}
	rows, err := a.db.Query(
		`SELECT o.id, u.username, o.city, o.temperature, o.wind_speed, o.pressure, o.humidity, o.precipitation, o.created
		 FROM observations o JOIN users u ON u.id = o.user_id
		 ORDER BY o.id DESC LIMIT $1`, maxAdminTickets)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	defer rows.Close()
	list, err := scanObservationRows(rows, true)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	if list == nil {
		list = []observationOut{}
	}
	httpx.JSON(w, 200, list)
}
