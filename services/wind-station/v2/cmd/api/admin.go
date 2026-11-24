package main

import (
	"net/http"

	"windstation/internal/httpx"
)

func (a *app) adminObservations(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireAdmin(w, r); !ok {
		return
	}
	list := []observationOut{}
	err := a.db.Table("observations o").
		Select(feedColumns).
		Joins("JOIN users u ON u.id = o.user_id").
		Order("o.id DESC").Limit(maxAdminTickets).
		Find(&list).Error
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, list)
}
