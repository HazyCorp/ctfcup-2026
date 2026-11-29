package main

import (
	"time"

	"windstation/internal/store"
)

func (a *app) cleaner() {
	for {
		time.Sleep(60 * time.Second)
		bound := float64(time.Now().Unix()) - float64(a.cfg.TTLSeconds)
		a.db.Where("created < ?", bound).Delete(&store.Session{})
		a.db.Where("created < ? AND is_admin = false", bound).Delete(&store.User{})
		if a.cfg.LoginFailTTL > 0 && a.logs != nil {
			a.logs.Where("created < ?",
				float64(time.Now().Unix())-float64(a.cfg.LoginFailTTL)).Delete(&store.LoginLog{})
		}
	}
}
