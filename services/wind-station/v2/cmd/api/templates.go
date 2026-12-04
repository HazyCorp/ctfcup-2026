package main

import (
	"net/http"

	"windstation/internal/alerttpl"
	"windstation/internal/httpx"
	"windstation/internal/store"
)

func (a *app) templateData(u *userRow) alerttpl.Data {
	fallback := alerttpl.Data{City: u.Username}
	var obs store.Observation
	err := a.db.Model(&store.Observation{}).
		Select("city, temperature, wind_speed, pressure, humidity, precipitation").
		Where("user_id = ?", u.ID).Order("id DESC").Take(&obs).Error
	if err != nil {
		return fallback
	}
	return alerttpl.Data{
		City:          obs.City,
		Temperature:   obs.Temperature,
		WindSpeed:     obs.WindSpeed,
		Pressure:      obs.Pressure,
		Humidity:      obs.Humidity,
		Precipitation: obs.Precipitation,
	}
}

const templateColumns = "id, text, created"

func (a *app) createTemplate(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var in templateIn
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if len(in.Template) < 1 || len(in.Template) > 4096 {
		httpx.Err(w, 422, "template from 1 to 4096 characters")
		return
	}
	if !alerttpl.Valid(in.Template) {
		httpx.Err(w, 422, "bad template")
		return
	}
	row := store.Template{UserID: u.ID, Text: in.Template, Created: nowF()}
	if err := a.db.Create(&row).Error; err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, templateOut{ID: row.ID, Text: row.Text, Created: row.Created})
}

func (a *app) listTemplates(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	list := []templateOut{}
	err := a.db.Model(&store.Template{}).
		Select(templateColumns).
		Where("user_id = ?", u.ID).Order("id DESC").Limit(maxList).
		Find(&list).Error
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, list)
}

func (a *app) previewTemplate(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var in templateIn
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
