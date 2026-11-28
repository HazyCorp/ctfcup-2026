package main

import (
	"database/sql"
	"net/http"
	"strconv"

	"github.com/lib/pq"

	"windstation/internal/httpx"
	"windstation/internal/markdown"
)

const maxTickets = 50
const maxAdminTickets = 200

func (a *app) createTicket(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var in struct {
		Text string `json:"text"`
	}
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if len(in.Text) < 3 || len(in.Text) > 4096 {
		httpx.Err(w, 422, "text from 3 to 4096 characters")
		return
	}
	var id int64
	var created float64
	err := a.tickets.QueryRow(
		`INSERT INTO tickets (user_id, text, created) VALUES ($1, $2, $3) RETURNING id, created`,
		u.ID, in.Text, nowF(),
	).Scan(&id, &created)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, ticketOut{ID: id, Text: in.Text, Created: created, Replies: []replyOut{}})
}

func collectTickets(rows *sql.Rows) ([]ticketOut, []int64, error) {
	var list []ticketOut
	var ids []int64
	for rows.Next() {
		var t ticketOut
		if err := rows.Scan(&t.ID, &t.Text, &t.Created); err != nil {
			return nil, nil, err
		}
		t.Replies = []replyOut{}
		list = append(list, t)
		ids = append(ids, t.ID)
	}
	return list, ids, rows.Err()
}

func (a *app) attachReplies(list []ticketOut, ids []int64) {
	if len(ids) == 0 {
		return
	}
	rows, err := a.tickets.Query(
		`SELECT id, ticket_id, text, created FROM ticket_replies WHERE ticket_id = ANY($1) ORDER BY id`,
		pq.Array(ids))
	if err != nil {
		return
	}
	defer rows.Close()
	byID := map[int64]*ticketOut{}
	for i := range list {
		byID[list[i].ID] = &list[i]
	}
	for rows.Next() {
		var rid, tid int64
		var text string
		var created float64
		if err := rows.Scan(&rid, &tid, &text, &created); err != nil {
			return
		}
		if t, ok := byID[tid]; ok {
			t.Replies = append(t.Replies, replyOut{ID: rid, Text: text, Created: created})
		}
	}
}

func (a *app) listTickets(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	q := r.URL.Query().Get("q")
	var rows *sql.Rows
	var err error
	if q != "" {
		rows, err = a.tickets.Query(
			`SELECT id, text, created FROM tickets
			 WHERE user_id = $1 AND text ILIKE '%' || $2 || '%' ORDER BY id DESC LIMIT $3`,
			u.ID, q, maxTickets)
	} else {
		rows, err = a.tickets.Query(
			`SELECT id, text, created FROM tickets WHERE user_id = $1 ORDER BY id DESC LIMIT $2`,
			u.ID, maxTickets)
	}
	if err != nil {
		httpx.Err(w, 400, "bad search")
		return
	}
	defer rows.Close()
	list, ids, err := collectTickets(rows)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	a.attachReplies(list, ids)
	if list == nil {
		list = []ticketOut{}
	}
	httpx.JSON(w, 200, list)
}

func (a *app) previewTicket(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var in struct {
		Markdown string `json:"markdown"`
	}
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if len(in.Markdown) > 4096 {
		httpx.Err(w, 422, "markdown too long")
		return
	}
	resolver := markdown.MakeResolver(u.Username, u.Context, a.lookupContext)
	httpx.JSON(w, 200, struct {
		HTML string `json:"html"`
	}{HTML: markdown.Render(in.Markdown, resolver)})
}

func (a *app) replyTicket(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireAdmin(w, r); !ok {
		return
	}
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil {
		httpx.Err(w, 400, "bad id")
		return
	}
	var in struct {
		Text string `json:"text"`
	}
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if len(in.Text) < 1 || len(in.Text) > 4096 {
		httpx.Err(w, 422, "text too long")
		return
	}
	var exists int64
	if err := a.tickets.QueryRow(`SELECT id FROM tickets WHERE id = $1`, id).Scan(&exists); err != nil {
		httpx.Err(w, 404, "ticket not found")
		return
	}
	if _, err := a.tickets.Exec(
		`INSERT INTO ticket_replies (ticket_id, text, created) VALUES ($1, $2, $3)`,
		id, in.Text, nowF(),
	); err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, okOut{OK: true})
}

func (a *app) adminTickets(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireAdmin(w, r); !ok {
		return
	}
	rows, err := a.tickets.Query(
		`SELECT id, user_id, text, created FROM tickets ORDER BY id DESC LIMIT $1`, maxAdminTickets)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	defer rows.Close()
	type adminTicket struct {
		ticketOut
		userID int64
	}
	var list []adminTicket
	var ids []int64
	var userIDs []int64
	for rows.Next() {
		var t adminTicket
		if err := rows.Scan(&t.ID, &t.userID, &t.Text, &t.Created); err != nil {
			httpx.Err(w, 500, "store error")
			return
		}
		t.Replies = []replyOut{}
		list = append(list, t)
		ids = append(ids, t.ID)
		userIDs = append(userIDs, t.userID)
	}
	names := map[int64]string{}
	if len(userIDs) > 0 {
		urows, err := a.db.Query(`SELECT id, username FROM users WHERE id = ANY($1)`, pq.Array(userIDs))
		if err == nil {
			defer urows.Close()
			for urows.Next() {
				var uid int64
				var name string
				if urows.Scan(&uid, &name) == nil {
					names[uid] = name
				}
			}
		}
	}
	repliesByTicket := map[int64][]replyOut{}
	if len(ids) > 0 {
		rrows, err := a.tickets.Query(
			`SELECT id, ticket_id, text, created FROM ticket_replies WHERE ticket_id = ANY($1) ORDER BY id`,
			pq.Array(ids))
		if err == nil {
			defer rrows.Close()
			for rrows.Next() {
				var rid, tid int64
				var text string
				var created float64
				if rrows.Scan(&rid, &tid, &text, &created) == nil {
					repliesByTicket[tid] = append(repliesByTicket[tid], replyOut{ID: rid, Text: text, Created: created})
				}
			}
		}
	}
	out := []adminTicketOut{}
	for _, t := range list {
		out = append(out, adminTicketOut{
			ID: t.ID, Username: names[t.userID], Text: t.Text,
			Created: t.Created, Replies: repliesByTicket[t.ID],
		})
	}
	httpx.JSON(w, 200, out)
}
