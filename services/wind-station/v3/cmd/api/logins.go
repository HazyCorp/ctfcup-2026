package main

import (
	"database/sql"
	"log"
	"net"
	"net/http"
	"strconv"
	"strings"

	"windstation/internal/httpx"
)

const (
	maxLogins     = 200
	defaultLogins = 50
	maxUserAgent  = 256
)

func realIP(r *http.Request) string {
	if v := r.Header.Get("X-Forwarded-For"); v != "" {
		first, _, _ := strings.Cut(v, ",")
		return strings.TrimSpace(first)
	}
	if v := r.Header.Get("X-Real-IP"); v != "" {
		return v
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func (a *app) logLogin(userID int64, username string, success bool, r *http.Request) {
	if a.logs == nil {
		return
	}
	agent := r.UserAgent()
	if len(agent) > maxUserAgent {
		agent = agent[:maxUserAgent]
	}
	var uid any
	if userID > 0 {
		uid = userID
	}
	if len(username) > 64 {
		username = username[:64]
	}
	_, err := a.logs.Exec(
		`INSERT INTO login_log (user_id, username, success, ip, user_agent, created) VALUES ($1, $2, $3, $4, $5, $6)`,
		uid, username, success, realIP(r), agent, nowF())
	if err != nil {
		log.Printf("login log: %v", err)
	}
}

func (a *app) adminLogins(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireAdmin(w, r); !ok {
		return
	}
	limit := defaultLogins
	if v := r.URL.Query().Get("limit"); v != "" {
		if n, err := strconv.Atoi(v); err == nil && n > 0 && n <= maxLogins {
			limit = n
		}
	}
	var rows *sql.Rows
	var err error
	if v := r.URL.Query().Get("user_id"); v != "" {
		uid, perr := strconv.ParseInt(v, 10, 64)
		if perr != nil {
			httpx.Err(w, 400, "bad user_id")
			return
		}
		rows, err = a.logs.Query(
			`SELECT id, user_id, username, success, ip, user_agent, created
			 FROM login_log WHERE user_id = $1 ORDER BY id DESC LIMIT $2`, uid, limit)
	} else {
		rows, err = a.logs.Query(
			`SELECT id, user_id, username, success, ip, user_agent, created
			 FROM login_log ORDER BY id DESC LIMIT $1`, limit)
	}
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	defer rows.Close()
	list := []loginOut{}
	for rows.Next() {
		var l loginOut
		var uid sql.NullInt64
		if err := rows.Scan(&l.ID, &uid, &l.Username, &l.Success, &l.IP, &l.UserAgent, &l.Created); err != nil {
			httpx.Err(w, 500, "store error")
			return
		}
		if uid.Valid {
			l.UserID = uid.Int64
		}
		list = append(list, l)
	}
	if err := rows.Err(); err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, list)
}
