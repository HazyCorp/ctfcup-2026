package main

import (
	"net/http"

	"windstation/internal/httpx"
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
	if _, err := a.db.Exec(`UPDATE users SET context = $1 WHERE id = $2`, in.Context, u.ID); err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, okOut{OK: true})
}

func (a *app) lookupContext(username string) (string, bool) {
	var ctx string
	err := a.db.QueryRow(`SELECT context FROM users WHERE username = $1`, username).Scan(&ctx)
	if err != nil {
		return "", false
	}
	return ctx, true
}
