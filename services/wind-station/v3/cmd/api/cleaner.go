package main

import (
	"time"
)

func (a *app) cleaner() {
	for {
		time.Sleep(60 * time.Second)
		bound := float64(time.Now().Unix()) - float64(a.cfg.TTLSeconds)
		a.db.Exec(`DELETE FROM sessions WHERE created < $1`, bound)
		a.db.Exec(`DELETE FROM users WHERE created < $1 AND is_admin = false`, bound)
		if a.cfg.LoginFailTTL > 0 && a.logs != nil {
			a.logs.Exec(`DELETE FROM login_log WHERE created < $1`,
				float64(time.Now().Unix())-float64(a.cfg.LoginFailTTL))
		}
	}
}
