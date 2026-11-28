package main

import (
	"net/http"
	"time"

	"windstation/internal/httpx"
	"windstation/internal/sec"
	"windstation/internal/store"
)

func nowF() float64 {
	return float64(time.Now().UnixMicro()) / 1e6
}

func (a *app) currentUser(r *http.Request) (*userRow, bool) {
	token := httpx.Bearer(r)
	if token == "" {
		return nil, false
	}
	var u userRow
	err := a.db.QueryRow(
		`SELECT u.id, u.username, u.context, u.is_admin
		 FROM users u JOIN sessions s ON s.user_id = u.id
		 WHERE s.token = $1`, token,
	).Scan(&u.ID, &u.Username, &u.Context, &u.IsAdmin)
	if err != nil {
		return nil, false
	}
	return &u, true
}

func (a *app) requireUser(w http.ResponseWriter, r *http.Request) (*userRow, bool) {
	u, ok := a.currentUser(r)
	if !ok {
		httpx.Err(w, 401, "auth required")
		return nil, false
	}
	return u, true
}

func (a *app) requireAdmin(w http.ResponseWriter, r *http.Request) (*userRow, bool) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return nil, false
	}
	if !u.IsAdmin {
		httpx.Err(w, 403, "admin required")
		return nil, false
	}
	return u, true
}

func (a *app) register(w http.ResponseWriter, r *http.Request) {
	var in credentialsIn
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if len(in.Username) < 3 || len(in.Username) > 64 || len(in.Password) < 6 || len(in.Password) > 128 {
		httpx.Err(w, 422, "login from 3 characters, password from 6")
		return
	}
	salt := sec.NewSalt()
	var id int64
	err := a.db.QueryRow(
		`INSERT INTO users (username, pass_hash, salt, context, is_admin, created)
		 VALUES ($1, $2, $3, $4, false, $5) RETURNING id`,
		in.Username, sec.HashPassword(in.Password, salt), salt, sec.NewContext(), nowF(),
	).Scan(&id)
	if store.IsUnique(err) {
		httpx.Err(w, 409, "username taken")
		return
	}
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	token := sec.NewToken()
	if _, err := a.db.Exec(`INSERT INTO sessions (token, user_id, created) VALUES ($1, $2, $3)`, token, id, nowF()); err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	a.logLogin(id, in.Username, true, r)
	httpx.JSON(w, 200, tokenOut{Token: token})
}

func (a *app) login(w http.ResponseWriter, r *http.Request) {
	var in credentialsIn
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	var id int64
	var passHash string
	var salt string
	var isAdmin bool
	err := a.db.QueryRow(
		`SELECT id, pass_hash, salt, is_admin FROM users WHERE username = $1`, in.Username,
	).Scan(&id, &passHash, &salt, &isAdmin)
	if err != nil {
		salt = sec.NewSalt()
		sec.HashPassword(in.Password, salt)
		a.logLogin(0, in.Username, false, r)
		httpx.Err(w, 401, "invalid credentials")
		return
	}
	if !sec.Equal(passHash, sec.HashPassword(in.Password, salt)) {
		a.logLogin(id, in.Username, false, r)
		httpx.Err(w, 401, "invalid credentials")
		return
	}
	token := sec.NewToken()
	if _, err := a.db.Exec(`INSERT INTO sessions (token, user_id, created) VALUES ($1, $2, $3)`, token, id, nowF()); err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	a.logLogin(id, in.Username, true, r)
	httpx.JSON(w, 200, tokenOut{Token: token, IsAdmin: isAdmin})
}

func (a *app) internalVerify(w http.ResponseWriter, r *http.Request) {
	if r.Header.Get("X-Wind-Station-Internal") != a.cfg.InternalSecret {
		httpx.Err(w, 403, "internal only")
		return
	}
	token := r.URL.Query().Get("token")
	if token == "" {
		httpx.Err(w, 401, "auth required")
		return
	}
	var u userRow
	err := a.db.QueryRow(
		`SELECT u.id, u.username, u.context, u.is_admin
		 FROM users u JOIN sessions s ON s.user_id = u.id
		 WHERE s.token = $1`, token,
	).Scan(&u.ID, &u.Username, &u.Context, &u.IsAdmin)
	if err != nil {
		httpx.Err(w, 401, "auth required")
		return
	}
	httpx.JSON(w, 200, struct {
		Username string `json:"username"`
		IsAdmin  bool   `json:"is_admin"`
	}{Username: u.Username, IsAdmin: u.IsAdmin})
}
