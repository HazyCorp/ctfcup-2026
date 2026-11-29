package main

import (
	"errors"
	"net/http"

	"gorm.io/gorm"

	"windstation/internal/httpx"
	"windstation/internal/store"
)

const (
	maxTopupAmount = 200000000
	historyLimit   = 50
)

var errInsufficient = errors.New("insufficient balance")

func (a *app) balanceOf(userID int64) (int64, error) {
	var row store.UserBalance
	err := a.pay.Select("balance").Where("id = ?", userID).Take(&row).Error
	return row.Balance, err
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
	var balance int64
	err := a.pay.Transaction(func(tx *gorm.DB) error {
		err := tx.Model(&store.UserBalance{}).Where("id = ?", userID).
			UpdateColumn("balance", gorm.Expr("balance + ?", amount)).Error
		if err != nil {
			return err
		}
		err = tx.Create(&store.Transaction{
			UserID: userID, Kind: kind, Amount: amount, Note: note, Created: nowF(),
		}).Error
		if err != nil {
			return err
		}
		var row store.UserBalance
		if err := tx.Select("balance").Where("id = ?", userID).Take(&row).Error; err != nil {
			return err
		}
		balance = row.Balance
		return nil
	})
	return balance, err
}

func (a *app) charge(userID int64, kind string, note string) (int64, error) {
	cost := a.cfg.ChatCost
	if cost <= 0 {
		return a.balanceOf(userID)
	}
	var balance int64
	err := a.pay.Transaction(func(tx *gorm.DB) error {
		res := tx.Model(&store.UserBalance{}).Where("id = ? AND balance >= ?", userID, cost).
			UpdateColumn("balance", gorm.Expr("balance - ?", cost))
		if res.Error != nil {
			return res.Error
		}
		if res.RowsAffected == 0 {
			return errInsufficient
		}
		err := tx.Create(&store.Transaction{
			UserID: userID, Kind: kind, Amount: -cost, Note: note, Created: nowF(),
		}).Error
		if err != nil {
			return err
		}
		var row store.UserBalance
		if err := tx.Select("balance").Where("id = ?", userID).Take(&row).Error; err != nil {
			return err
		}
		balance = row.Balance
		return nil
	})
	if err != nil {
		return 0, err
	}
	return balance, nil
}

func (a *app) balanceHistory(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var rows []store.Transaction
	err := a.pay.Where("user_id = ?", u.ID).Order("id DESC").Limit(historyLimit).
		Find(&rows).Error
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	list := make([]transactionOut, 0, len(rows))
	for _, t := range rows {
		list = append(list, transactionOut{ID: t.ID, Kind: t.Kind, Amount: t.Amount,
			Note: t.Note, Created: t.Created})
	}
	balance, err := a.balanceOf(u.ID)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, map[string]any{"balance": balance, "transactions": list})
}
