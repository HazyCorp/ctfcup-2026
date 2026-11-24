package main

import (
	"log"
	"net"
	"net/http"
	"strconv"
	"strings"

	"windstation/internal/httpx"
	"windstation/internal/store"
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
	if len(username) > 64 {
		username = username[:64]
	}
	entry := store.LoginLog{
		Username:  username,
		Success:   success,
		IP:        realIP(r),
		UserAgent: agent,
		Created:   nowF(),
	}
	if userID > 0 {
		id := userID
		entry.UserID = &id
	}
	if err := a.logs.Create(&entry).Error; err != nil {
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
	query := a.logs.Model(&store.LoginLog{})
	if v := r.URL.Query().Get("user_id"); v != "" {
		uid, perr := strconv.ParseInt(v, 10, 64)
		if perr != nil {
			httpx.Err(w, 400, "bad user_id")
			return
		}
		query = query.Where("user_id = ?", uid)
	}
	var rows []store.LoginLog
	if err := query.Order("id DESC").Limit(limit).Find(&rows).Error; err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	list := make([]loginOut, 0, len(rows))
	for _, l := range rows {
		out := loginOut{
			ID: l.ID, Username: l.Username, Success: l.Success,
			IP: l.IP, UserAgent: l.UserAgent, Created: l.Created,
		}
		if l.UserID != nil {
			out.UserID = *l.UserID
		}
		list = append(list, out)
	}
	httpx.JSON(w, 200, list)
}
