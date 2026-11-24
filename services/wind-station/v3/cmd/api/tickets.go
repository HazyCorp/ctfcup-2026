package main

import (
	"net/http"
	"strconv"

	"windstation/internal/httpx"
	"windstation/internal/markdown"
	"windstation/internal/store"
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
	row := store.Ticket{UserID: u.ID, Text: in.Text, Created: nowF()}
	if err := a.tickets.Create(&row).Error; err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, ticketOut{ID: row.ID, Text: row.Text, Created: row.Created,
		Replies: []replyOut{}})
}

func toTicketOut(rows []store.Ticket) []ticketOut {
	list := make([]ticketOut, 0, len(rows))
	for _, t := range rows {
		list = append(list, ticketOut{ID: t.ID, Text: t.Text, Created: t.Created, Replies: []replyOut{}})
	}
	return list
}

func (a *app) attachReplies(list []ticketOut, ids []int64) {
	if len(ids) == 0 {
		return
	}
	var replies []store.TicketReply
	if err := a.tickets.Where("ticket_id IN ?", ids).Order("id").Find(&replies).Error; err != nil {
		return
	}
	byID := map[int64]*ticketOut{}
	for i := range list {
		byID[list[i].ID] = &list[i]
	}
	for _, rp := range replies {
		if t, ok := byID[rp.TicketID]; ok {
			t.Replies = append(t.Replies, replyOut{ID: rp.ID, Text: rp.Text, Created: rp.Created})
		}
	}
}

func (a *app) listTickets(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	query := a.tickets.Model(&store.Ticket{}).Where("user_id = ?", u.ID)
	if q := r.URL.Query().Get("q"); q != "" {
		query = query.Where("text ILIKE ?", "%"+q+"%")
	}
	var rows []store.Ticket
	if err := query.Order("id DESC").Limit(maxTickets).Find(&rows).Error; err != nil {
		httpx.Err(w, 400, "bad search")
		return
	}
	list := toTicketOut(rows)
	ids := make([]int64, 0, len(list))
	for _, t := range list {
		ids = append(ids, t.ID)
	}
	a.attachReplies(list, ids)
	httpx.JSON(w, 200, list)
}

func (a *app) observerTickets(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireUser(w, r); !ok {
		return
	}
	userID, err := strconv.ParseInt(r.PathValue("userID"), 10, 64)
	if err != nil || userID < 1 {
		httpx.Err(w, 400, "bad observer id")
		return
	}
	var rows []store.Ticket
	if err := a.tickets.Model(&store.Ticket{}).Where("user_id = ?", userID).
		Order("id DESC").Limit(maxTickets).Find(&rows).Error; err != nil {
		httpx.Err(w, 400, "bad search")
		return
	}
	list := toTicketOut(rows)
	ids := make([]int64, 0, len(list))
	for _, t := range list {
		ids = append(ids, t.ID)
	}
	a.attachReplies(list, ids)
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
	var existing store.Ticket
	if err := a.tickets.Where("id = ?", id).Take(&existing).Error; err != nil {
		httpx.Err(w, 404, "ticket not found")
		return
	}
	err = a.tickets.Create(&store.TicketReply{TicketID: id, Text: in.Text, Created: nowF()}).Error
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, okOut{OK: true})
}

func (a *app) adminTickets(w http.ResponseWriter, r *http.Request) {
	if _, ok := a.requireAdmin(w, r); !ok {
		return
	}
	var rows []store.Ticket
	if err := a.tickets.Model(&store.Ticket{}).Order("id DESC").Limit(maxAdminTickets).
		Find(&rows).Error; err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	ids := make([]int64, 0, len(rows))
	userIDs := make([]int64, 0, len(rows))
	for _, t := range rows {
		ids = append(ids, t.ID)
		userIDs = append(userIDs, t.UserID)
	}
	names := map[int64]string{}
	if len(userIDs) > 0 {
		var users []store.User
		err := a.db.Select("id", "username").Where("id IN ?", userIDs).Find(&users).Error
		if err == nil {
			for _, usr := range users {
				names[usr.ID] = usr.Username
			}
		}
	}
	repliesByTicket := map[int64][]replyOut{}
	if len(ids) > 0 {
		var replies []store.TicketReply
		err := a.tickets.Where("ticket_id IN ?", ids).Order("id").Find(&replies).Error
		if err == nil {
			for _, rp := range replies {
				repliesByTicket[rp.TicketID] = append(repliesByTicket[rp.TicketID],
					replyOut{ID: rp.ID, Text: rp.Text, Created: rp.Created})
			}
		}
	}
	out := []adminTicketOut{}
	for _, t := range rows {
		replies := repliesByTicket[t.ID]
		if replies == nil {
			replies = []replyOut{}
		}
		out = append(out, adminTicketOut{
			ID: t.ID, Username: names[t.UserID], Text: t.Text,
			Created: t.Created, Replies: replies,
		})
	}
	httpx.JSON(w, 200, out)
}
