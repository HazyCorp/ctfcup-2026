package main

type userRow struct {
	ID       int64
	Username string
	Context  string
	IsAdmin  bool
}

type credentialsIn struct {
	Username string `json:"username"`
	Password string `json:"password"`
}

type tokenOut struct {
	Token   string `json:"token"`
	IsAdmin bool   `json:"is_admin"`
}

type contextOut struct {
	Username string `json:"username"`
	Context  string `json:"context"`
	IsAdmin  bool   `json:"is_admin"`
	Balance  int64  `json:"balance"`
}

type contextIn struct {
	Context string `json:"context"`
}

type okOut struct {
	OK bool `json:"ok"`
}

type observationIn struct {
	City          string  `json:"city"`
	Temperature   float64 `json:"temperature"`
	WindSpeed     float64 `json:"wind_speed"`
	Pressure      float64 `json:"pressure"`
	Humidity      float64 `json:"humidity"`
	Precipitation float64 `json:"precipitation"`
}

type observationOut struct {
	ID            int64   `json:"id"`
	Username      string  `json:"username,omitempty"`
	City          string  `json:"city"`
	Temperature   float64 `json:"temperature"`
	WindSpeed     float64 `json:"wind_speed"`
	Pressure      float64 `json:"pressure"`
	Humidity      float64 `json:"humidity"`
	Precipitation float64 `json:"precipitation"`
	Created       float64 `json:"created"`
}

type replyOut struct {
	ID      int64   `json:"id"`
	Text    string  `json:"text"`
	Created float64 `json:"created"`
}

type ticketOut struct {
	ID      int64      `json:"id"`
	Text    string     `json:"text"`
	Created float64    `json:"created"`
	Replies []replyOut `json:"replies"`
}

type balanceOut struct {
	Username string `json:"username"`
	Balance  int64  `json:"balance"`
	ChatCost int64  `json:"chat_cost"`
}

type transactionOut struct {
	ID      int64   `json:"id"`
	Kind    string  `json:"kind"`
	Amount  int64   `json:"amount"`
	Note    string  `json:"note"`
	Created float64 `json:"created"`
}

type loginOut struct {
	ID        int64   `json:"id"`
	UserID    int64   `json:"user_id,omitempty"`
	Username  string  `json:"username"`
	Success   bool    `json:"success"`
	IP        string  `json:"ip"`
	UserAgent string  `json:"user_agent"`
	Created   float64 `json:"created"`
}

type observerOut struct {
	ID           int64   `json:"id"`
	Username     string  `json:"username"`
	Context      string  `json:"context"`
	City         string  `json:"city,omitempty"`
	Observations int64   `json:"observations"`
	Created      float64 `json:"created"`
}

type adminTicketOut struct {
	ID       int64      `json:"id"`
	Username string     `json:"username"`
	Text     string     `json:"text"`
	Created  float64    `json:"created"`
	Replies  []replyOut `json:"replies"`
}
