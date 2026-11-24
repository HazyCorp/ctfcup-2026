package main

import (
	"net/http"

	"windstation/internal/httpx"
	"windstation/internal/store"
)

func (a *app) observerProfile(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	name := r.URL.Query().Get("user")
	if name == "" {
		name = u.Username
	}
	var row store.User
	err := a.db.Select("id", "username", "context", "created").
		Where("username = ?", name).Take(&row).Error
	if err != nil {
		httpx.Err(w, 404, "observer not found")
		return
	}
	if row.ID != u.ID && !u.IsAdmin {
		httpx.Err(w, 403, "forbidden")
		return
	}
	var total int64
	a.db.Model(&store.Observation{}).Where("user_id = ?", row.ID).Count(&total)
	city := ""
	var last store.Observation
	if err := a.db.Select("city").Where("user_id = ?", row.ID).Order("id DESC").Take(&last).Error; err == nil {
		city = last.City
	}
	httpx.JSON(w, 200, observerOut{
		ID:           row.ID,
		Username:     row.Username,
		Context:      row.Context,
		City:         city,
		Observations: total,
		Created:      row.Created,
	})
}
