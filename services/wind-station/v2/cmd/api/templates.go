package main

import (
	"database/sql"
	"net/http"

	"windstation/internal/alerttpl"
	"windstation/internal/httpx"
)

func (a *app) templateData(u *userRow) alerttpl.Data {
	data := alerttpl.Data{City: u.Username}
	var obs observationIn
	err := a.db.QueryRow(
		`SELECT city, temperature, wind_speed, pressure, humidity, precipitation
		 FROM observations WHERE user_id = $1 ORDER BY id DESC LIMIT 1`, u.ID,
	).Scan(&obs.City, &obs.Temperature, &obs.WindSpeed, &obs.Pressure, &obs.Humidity, &obs.Precipitation)
	if err == nil {
		data = alerttpl.Data{
			City:          obs.City,
			Temperature:   obs.Temperature,
			WindSpeed:     obs.WindSpeed,
			Pressure:      obs.Pressure,
			Humidity:      obs.Humidity,
			Precipitation: obs.Precipitation,
		}
	} else if err != sql.ErrNoRows {
		return alerttpl.Data{City: u.Username}
	}
	return data
}

func (a *app) previewTemplate(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var in struct {
		Template string `json:"template"`
	}
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if len(in.Template) < 1 || len(in.Template) > 4096 {
		httpx.Err(w, 422, "template from 1 to 4096 characters")
		return
	}
	text, err := alerttpl.Preview(in.Template, a.templateData(u))
	if err != nil {
		httpx.Err(w, 400, "bad template")
		return
	}
	httpx.JSON(w, 200, struct {
		Text string `json:"text"`
	}{Text: text})
}
