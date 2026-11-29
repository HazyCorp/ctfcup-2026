package main

import (
	"net/http"

	"windstation/internal/httpx"
	"windstation/internal/store"
)

const maxList = 50

const observationColumns = "id, city, temperature, wind_speed, pressure, humidity, precipitation, created"

const feedColumns = "o.id, u.username, o.city, o.temperature, o.wind_speed, o.pressure, o.humidity, o.precipitation, o.created"

func validObservation(in observationIn) bool {
	return len(in.City) >= 2 && len(in.City) <= 64 &&
		in.Temperature >= -90 && in.Temperature <= 60 &&
		in.WindSpeed >= 0 && in.WindSpeed <= 200 &&
		in.Pressure >= 600 && in.Pressure <= 1100 &&
		in.Humidity >= 0 && in.Humidity <= 100 &&
		in.Precipitation >= 0 && in.Precipitation <= 2000
}

func (a *app) createObservation(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	var in observationIn
	if err := httpx.Decode(w, r, &in); err != nil {
		httpx.Err(w, 400, "bad json")
		return
	}
	if !validObservation(in) {
		httpx.Err(w, 422, "check the values")
		return
	}
	row := store.Observation{
		UserID:        u.ID,
		City:          in.City,
		Temperature:   in.Temperature,
		WindSpeed:     in.WindSpeed,
		Pressure:      in.Pressure,
		Humidity:      in.Humidity,
		Precipitation: in.Precipitation,
		Created:       nowF(),
	}
	if err := a.db.Create(&row).Error; err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	out := observationOut{ID: row.ID, City: row.City, Temperature: row.Temperature,
		WindSpeed: row.WindSpeed, Pressure: row.Pressure, Humidity: row.Humidity,
		Precipitation: row.Precipitation, Created: row.Created}
	httpx.JSON(w, 200, out)
}

func (a *app) listObservations(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	list := []observationOut{}
	err := a.db.Model(&store.Observation{}).
		Select(observationColumns).
		Where("user_id = ?", u.ID).Order("id DESC").Limit(maxList).
		Find(&list).Error
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, list)
}

func (a *app) feed(w http.ResponseWriter, r *http.Request) {
	list := []observationOut{}
	err := a.db.Table("observations o").
		Select(feedColumns).
		Joins("JOIN users u ON u.id = o.user_id").
		Order("o.id DESC").Limit(maxList).
		Find(&list).Error
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	httpx.JSON(w, 200, list)
}
