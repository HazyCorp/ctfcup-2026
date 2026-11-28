package store

import (
	"database/sql"
	"errors"
	"log"
	"time"

	"github.com/lib/pq"

	"windstation/internal/sec"
)

var schema = []string{
	`CREATE TABLE IF NOT EXISTS users (
		id BIGSERIAL PRIMARY KEY,
		username TEXT UNIQUE NOT NULL,
		pass_hash TEXT NOT NULL,
		salt TEXT NOT NULL,
		context TEXT NOT NULL DEFAULT '',
		is_admin BOOLEAN NOT NULL DEFAULT false,
		created DOUBLE PRECISION NOT NULL DEFAULT 0
	)`,
	`CREATE TABLE IF NOT EXISTS sessions (
		token TEXT PRIMARY KEY,
		user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
		created DOUBLE PRECISION NOT NULL DEFAULT 0
	)`,
	`CREATE TABLE IF NOT EXISTS observations (
		id BIGSERIAL PRIMARY KEY,
		user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
		city TEXT NOT NULL DEFAULT '',
		temperature DOUBLE PRECISION NOT NULL DEFAULT 0,
		wind_speed DOUBLE PRECISION NOT NULL DEFAULT 0,
		pressure DOUBLE PRECISION NOT NULL DEFAULT 0,
		humidity DOUBLE PRECISION NOT NULL DEFAULT 0,
		precipitation DOUBLE PRECISION NOT NULL DEFAULT 0,
		created DOUBLE PRECISION NOT NULL DEFAULT 0
	)`,
	`CREATE TABLE IF NOT EXISTS uploads (
		id TEXT PRIMARY KEY,
		user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
		name TEXT NOT NULL DEFAULT '',
		content_type TEXT NOT NULL DEFAULT 'application/octet-stream',
		created DOUBLE PRECISION NOT NULL DEFAULT 0
	)`,
	`CREATE TABLE IF NOT EXISTS tickets (
		id BIGSERIAL PRIMARY KEY,
		user_id BIGINT NOT NULL,
		text TEXT NOT NULL,
		created DOUBLE PRECISION NOT NULL DEFAULT 0
	)`,
	`CREATE TABLE IF NOT EXISTS ticket_replies (
		id BIGSERIAL PRIMARY KEY,
		ticket_id BIGINT NOT NULL,
		text TEXT NOT NULL,
		created DOUBLE PRECISION NOT NULL DEFAULT 0
	)`,
	`CREATE TABLE IF NOT EXISTS transactions (
		id BIGSERIAL PRIMARY KEY,
		user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
		kind TEXT NOT NULL DEFAULT '',
		amount BIGINT NOT NULL DEFAULT 0,
		note TEXT NOT NULL DEFAULT '',
		created DOUBLE PRECISION NOT NULL DEFAULT 0
	)`,
	`CREATE TABLE IF NOT EXISTS login_log (
		id BIGSERIAL PRIMARY KEY,
		user_id BIGINT,
		username TEXT NOT NULL DEFAULT '',
		success BOOLEAN NOT NULL DEFAULT true,
		ip TEXT NOT NULL DEFAULT '',
		user_agent TEXT NOT NULL DEFAULT '',
		created DOUBLE PRECISION NOT NULL DEFAULT 0
	)`,
	`CREATE INDEX IF NOT EXISTS transactions_user_idx ON transactions (user_id, id DESC)`,
	`CREATE INDEX IF NOT EXISTS login_log_user_idx ON login_log (user_id, id DESC)`,
}

var migrations = []string{
	`ALTER TABLE observations ADD COLUMN IF NOT EXISTS city text NOT NULL DEFAULT ''`,
	`ALTER TABLE users ADD COLUMN IF NOT EXISTS is_admin boolean NOT NULL DEFAULT false`,
	`ALTER TABLE users ADD COLUMN IF NOT EXISTS balance bigint NOT NULL DEFAULT 0`,
}

var roleSetup = []string{
	`DO $$ BEGIN CREATE ROLE wind_app LOGIN PASSWORD 'wind_app'; EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`DO $$ BEGIN CREATE ROLE wind_tickets LOGIN PASSWORD 'wind_tickets'; EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`DO $$ BEGIN CREATE ROLE wind_pay LOGIN PASSWORD 'wind_pay'; EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`DO $$ BEGIN CREATE ROLE wind_logs LOGIN PASSWORD 'wind_logs'; EXCEPTION WHEN duplicate_object THEN NULL; END $$`,
	`GRANT SELECT, INSERT, UPDATE, DELETE ON users, sessions, observations, uploads TO wind_app`,
	`GRANT USAGE, SELECT ON SEQUENCE users_id_seq, observations_id_seq TO wind_app`,
	`GRANT SELECT, INSERT ON tickets, ticket_replies TO wind_tickets`,
	`GRANT USAGE, SELECT ON SEQUENCE tickets_id_seq, ticket_replies_id_seq TO wind_tickets`,
	`GRANT SELECT (id), SELECT (balance), UPDATE (balance) ON users TO wind_pay`,
	`GRANT SELECT, INSERT ON transactions TO wind_pay`,
	`GRANT USAGE, SELECT ON SEQUENCE transactions_id_seq TO wind_pay`,
	`GRANT SELECT, INSERT, DELETE ON login_log TO wind_logs`,
	`GRANT USAGE, SELECT ON SEQUENCE login_log_id_seq TO wind_logs`,
}

func Setup(setupDSN string) error {
	db, err := openWithRetry(setupDSN, 60)
	if err != nil {
		return err
	}
	defer db.Close()
	for _, stmt := range append(append([]string{}, schema...), append(migrations, roleSetup...)...) {
		if _, err := db.Exec(stmt); err != nil {
			return err
		}
	}
	return nil
}

func Open(dsn string) (*sql.DB, error) {
	return openWithRetry(dsn, 60)
}

func openWithRetry(dsn string, attempts int) (*sql.DB, error) {
	var db *sql.DB
	var err error
	for i := 0; i < attempts; i++ {
		db, err = sql.Open("postgres", dsn)
		if err == nil {
			db.SetMaxOpenConns(8)
			err = db.Ping()
			if err == nil {
				return db, nil
			}
			db.Close()
		}
		time.Sleep(2 * time.Second)
	}
	return nil, err
}

func SeedAdmin(db *sql.DB, user, password string) error {
	if user == "" || password == "" {
		return nil
	}
	var id int64
	var isAdmin bool
	err := db.QueryRow(`SELECT id, is_admin FROM users WHERE username = $1`, user).Scan(&id, &isAdmin)
	if errors.Is(err, sql.ErrNoRows) {
		salt := sec.NewSalt()
		_, err = db.Exec(
			`INSERT INTO users (username, pass_hash, salt, context, is_admin, created) VALUES ($1, $2, $3, $4, true, $5)`,
			user, sec.HashPassword(password, salt), salt, sec.NewContext(), float64(time.Now().Unix()),
		)
		return err
	}
	if err != nil {
		return err
	}
	if !isAdmin {
		_, err = db.Exec(`UPDATE users SET is_admin = true WHERE id = $1`, id)
	}
	return err
}

func IsUnique(err error) bool {
	var pe *pq.Error
	return errors.As(err, &pe) && pe.Code == "23505"
}

func LogSetupError(err error) {
	log.Fatal(err)
}
