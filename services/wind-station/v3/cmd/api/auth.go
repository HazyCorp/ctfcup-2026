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
	err := a.db.Table("users u").
		Select("u.id, u.username, u.context, u.is_admin").
		Joins("JOIN sessions s ON s.user_id = u.id").
		Where("s.token = ?", token).
		Take(&u).Error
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

func (a *app) newSession(userID int64) (string, error) {
	token := sec.NewToken()
	err := a.db.Create(&store.Session{Token: token, UserID: userID, Created: nowF()}).Error
	return token, err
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
	user := store.User{
		Username: in.Username,
		PassHash: sec.HashPassword(in.Password, salt),
		Salt:     salt,
		Context:  sec.NewContext(),
		Created:  nowF(),
	}
	if err := a.db.Create(&user).Error; err != nil {
		if store.IsUnique(err) {
			httpx.Err(w, 409, "username taken")
			return
		}
		httpx.Err(w, 500, "store error")
		return
	}
	token, err := a.newSession(user.ID)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	a.logLogin(user.ID, user.Username, true, r)
	httpx.JSON(w, 200, tokenOut{Token: token})
}

func (a *app) login(w http.ResponseWriter, r *http.Request) {
	var in credentialsIn
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	var existing store.User
	err := a.db.Select("id, pass_hash, salt, is_admin").
		Where("username = ?", in.Username).Take(&existing).Error
	if err != nil {
		salt := sec.NewSalt()
		sec.HashPassword(in.Password, salt)
		a.logLogin(0, in.Username, false, r)
		httpx.Err(w, 401, "invalid credentials")
		return
	}
	if !sec.Equal(existing.PassHash, sec.HashPassword(in.Password, existing.Salt)) {
		a.logLogin(existing.ID, in.Username, false, r)
		httpx.Err(w, 401, "invalid credentials")
		return
	}
	token, err := a.newSession(existing.ID)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	a.logLogin(existing.ID, in.Username, true, r)
	httpx.JSON(w, 200, tokenOut{Token: token, IsAdmin: existing.IsAdmin})
}

func (a *app) internalVerify(w http.ResponseWriter, r *http.Request) {
	if a.cfg.InternalSecret == "" || r.Header.Get("X-Wind-Station-Internal") != a.cfg.InternalSecret {
		httpx.Err(w, 403, "internal only")
		return
	}
	token := r.URL.Query().Get("token")
	if token == "" {
		httpx.Err(w, 401, "auth required")
		return
	}
	var u userRow
	err := a.db.Table("users u").
		Select("u.id, u.username, u.context, u.is_admin").
		Joins("JOIN sessions s ON s.user_id = u.id").
		Where("s.token = ?", token).
		Take(&u).Error
	if err != nil {
		httpx.Err(w, 401, "auth required")
		return
	}
	httpx.JSON(w, 200, struct {
		Username string `json:"username"`
		IsAdmin  bool   `json:"is_admin"`
	}{Username: u.Username, IsAdmin: u.IsAdmin})
}
