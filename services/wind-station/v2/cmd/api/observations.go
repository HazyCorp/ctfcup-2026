package main

import (
	"database/sql"
	"net/http"

	"windstation/internal/httpx"
)

const maxList = 50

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
	var id int64
	err := a.db.QueryRow(
		`INSERT INTO observations (user_id, city, temperature, wind_speed, pressure, humidity, precipitation, created)
		 VALUES ($1, $2, $3, $4, $5, $6, $7, $8) RETURNING id`,
		u.ID, in.City, in.Temperature, in.WindSpeed, in.Pressure, in.Humidity, in.Precipitation, nowF(),
	).Scan(&id)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	out := observationOut{ID: id, City: in.City, Temperature: in.Temperature,
		WindSpeed: in.WindSpeed, Pressure: in.Pressure, Humidity: in.Humidity,
		Precipitation: in.Precipitation, Created: nowF()}
	httpx.JSON(w, 200, out)
}

func scanObservationRows(rows *sql.Rows, withUser bool) ([]observationOut, error) {
	var list []observationOut
	for rows.Next() {
		var o observationOut
		var err error
		if withUser {
			err = rows.Scan(&o.ID, &o.Username, &o.City, &o.Temperature, &o.WindSpeed,
				&o.Pressure, &o.Humidity, &o.Precipitation, &o.Created)
		} else {
			err = rows.Scan(&o.ID, &o.City, &o.Temperature, &o.WindSpeed,
				&o.Pressure, &o.Humidity, &o.Precipitation, &o.Created)
		}
		if err != nil {
			return nil, err
		}
		list = append(list, o)
	}
	return list, rows.Err()
}

func (a *app) listObservations(w http.ResponseWriter, r *http.Request) {
	u, ok := a.requireUser(w, r)
	if !ok {
		return
	}
	rows, err := a.db.Query(
		`SELECT id, city, temperature, wind_speed, pressure, humidity, precipitation, created
		 FROM observations WHERE user_id = $1 ORDER BY id DESC LIMIT $2`, u.ID, maxList)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	defer rows.Close()
	list, err := scanObservationRows(rows, false)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	if list == nil {
		list = []observationOut{}
	}
	httpx.JSON(w, 200, list)
}

func (a *app) feed(w http.ResponseWriter, r *http.Request) {
	rows, err := a.db.Query(
		`SELECT o.id, u.username, o.city, o.temperature, o.wind_speed, o.pressure, o.humidity, o.precipitation, o.created
		 FROM observations o JOIN users u ON u.id = o.user_id
		 ORDER BY o.id DESC LIMIT $1`, maxList)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	defer rows.Close()
	list, err := scanObservationRows(rows, true)
	if err != nil {
		httpx.Err(w, 500, "store error")
		return
	}
	if list == nil {
		list = []observationOut{}
	}
	httpx.JSON(w, 200, list)
}
