package main

import (
	"net/http"

	"windstation/internal/httpx"
	"windstation/internal/store"
)

func (a *app) getContext(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	balance, err := a.balanceOf(u.ID)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, contextOut{Username: u.Username, Context: u.Context, IsAdmin: u.IsAdmin, Balance: balance})
}

func (a *app) setContext(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var in contextIn
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if len(in.Context) < 1 || len(in.Context) > 4096 {
		httpx.Err(w, 422, "context from 1 to 4096 characters")
		return
	}
	err := a.db.Model(&store.User{}).Where("id = ?", u.ID).
		UpdateColumn("context", in.Context).Error
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, okOut{OK: true})
}

func (a *app) lookupContext(username string) (string, bool) {
	var row store.User
	err := a.db.Select("context").Where("username = ?", username).Take(&row).Error
	if err != nil {
		return "", false
	}
	return row.Context, true
}
