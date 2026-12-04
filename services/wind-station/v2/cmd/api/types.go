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

type templateIn struct {
	Template string `json:"template"`
}

type templateOut struct {
	ID      int64   `json:"id"`
	Text    string  `json:"text"`
	Created float64 `json:"created"`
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

type adminTicketOut struct {
	ID       int64      `json:"id"`
	Username string     `json:"username"`
	Text     string     `json:"text"`
	Created  float64    `json:"created"`
	Replies  []replyOut `json:"replies"`
}
