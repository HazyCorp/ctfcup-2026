package main

import (
	"database/sql"
	"errors"
	"net/http"

	"windstation/internal/httpx"
)

const (
	maxTopupAmount = 200000000
	historyLimit   = 50
)

var errInsufficient = errors.New("insufficient balance")

func (a *app) balanceOf(userID int64) (int64, error) {
	var balance int64
	err := a.pay.QueryRow(`SELECT balance FROM users WHERE id = $1`, userID).Scan(&balance)
	return balance, err
}

func (a *app) getBalance(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	balance, err := a.balanceOf(u.ID)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, balanceOut{Username: u.Username, Balance: balance, ChatCost: a.cfg.ChatCost})
}

func (a *app) topupBalance(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var in struct {
		Amount int64  `json:"amount"`
		Method string `json:"method"`
	}
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if in.Amount < 100 || in.Amount > maxTopupAmount {
		httpx.Err(w, 422, "amount from 100 to 200000000 kopecks")
		return
	}
	method := in.Method
	switch method {
	case "card", "sbp", "invoice":
	default:
		method = "card"
	}
	balance, err := a.postTransaction(u.ID, "topup", in.Amount, method)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, balanceOut{Username: u.Username, Balance: balance, ChatCost: a.cfg.ChatCost})
}

func (a *app) postTransaction(userID int64, kind string, amount int64, note string) (int64, error) {
	tx, err := a.pay.Begin()
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	var balance int64
	err = tx.QueryRow(`UPDATE users SET balance = balance + $1 WHERE id = $2 RETURNING balance`,
		amount, userID).Scan(&balance)
	if err != nil {
		return 0, err
	}
	_, err = tx.Exec(`INSERT INTO transactions (user_id, kind, amount, note, created) VALUES ($1, $2, $3, $4, $5)`,
		userID, kind, amount, note, nowF())
	if err != nil {
		return 0, err
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return balance, nil
}

func (a *app) charge(userID int64, kind string, note string) (int64, error) {
	cost := a.cfg.ChatCost
	if cost <= 0 {
		balance, err := a.balanceOf(userID)
		return balance, err
	}
	tx, err := a.pay.Begin()
	if err != nil {
		return 0, err
	}
	defer tx.Rollback()
	var balance int64
	err = tx.QueryRow(`UPDATE users SET balance = balance - $1 WHERE id = $2 AND balance >= $1 RETURNING balance`,
		cost, userID).Scan(&balance)
	if errors.Is(err, sql.ErrNoRows) {
		return 0, errInsufficient
	}
	if err != nil {
		return 0, err
	}
	_, err = tx.Exec(`INSERT INTO transactions (user_id, kind, amount, note, created) VALUES ($1, $2, $3, $4, $5)`,
		userID, kind, -cost, note, nowF())
	if err != nil {
		return 0, err
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return balance, nil
}

func (a *app) balanceHistory(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	rows, err := a.pay.Query(
		`SELECT id, kind, amount, note, created FROM transactions WHERE user_id = $1 ORDER BY id DESC LIMIT $2`,
		u.ID, historyLimit)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	defer rows.Close()
	list := []transactionOut{}
	for rows.Next() {
		var t transactionOut
		if err := rows.Scan(&t.ID, &t.Kind, &t.Amount, &t.Note, &t.Created); err != nil {
			httpx.Err(w, 500, "store error")
			return
		}
		list = append(list, t)
	}
	balance, err := a.balanceOf(u.ID)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, map[string]any{"balance": balance, "transactions": list})
}
