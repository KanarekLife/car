// Package importer reads the files of other apps, and this app's own backups, into
// mutations. Nothing is stored here: the caller shows a preview first.
package importer

import (
	"archive/zip"
	"bytes"
	"database/sql"
	"encoding/csv"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"math"
	"os"
	"path"
	"strconv"
	"strings"
	"time"

	_ "modernc.org/sqlite" // Autu Mandu and CarBudget databases

	"github.com/KanarekLife/car/internal/car"
	"github.com/KanarekLife/car/internal/store"
)

// Options are what the files don't say.
type Options struct {
	Currency string
	Zone     *time.Location
	CarID    string    // the car trips are added to
	Existing *car.Data // that car's data, to skip trips it already has
}

// File is an attachment of a backup.
type File struct {
	CarID, ID string
	store.File
}

// Result is what a file contains.
type Result struct {
	Format    string           `json:"format"`
	Cars      []string         `json:"cars"`
	Counts    map[string]int   `json:"counts"`
	Skipped   []string         `json:"skipped"`
	Mutations []store.Mutation `json:"-"`
	Files     []File           `json:"-"`
}

const maxUnpacked = 256 << 20

type row map[string]string

func (r row) num(k string) float64 {
	f, _ := strconv.ParseFloat(strings.ReplaceAll(r[k], ",", ""), 64) // Autu Mandu groups thousands
	return f
}
func (r row) int(k string) int64   { return int64(math.Round(r.num(k))) }
func (r row) minor(k string) int64 { return int64(math.Round(r.num(k) * 100)) }
func (r row) milli(k string) int64 { return int64(math.Round(r.num(k) * 1000)) }
func (r row) bool(k string) bool   { return r[k] == "true" || r[k] == "1" }
func (r row) coord(k string) *float64 {
	if r[k] == "" {
		return nil
	}
	f := r.num(k)
	return &f
}

// Read recognises a file by its content.
func Read(data []byte, o Options) (*Result, error) {
	res := &Result{Cars: []string{}, Counts: map[string]int{}, Skipped: []string{}}
	switch {
	case bytes.HasPrefix(data, []byte("SQLite format 3\x00")):
		tables, err := readSQLite(data)
		if err != nil {
			return nil, err
		}
		if tables["CarBudget"] != nil {
			res.Format = "CarBudget"
			return res, res.carBudget(tables, o)
		}
		if tables["car"] == nil || tables["refueling"] == nil {
			return nil, errors.New("this database is from neither Autu Mandu nor CarBudget")
		}
		res.Format = "Autu Mandu"
		return res, res.autuMandu(tables, o)
	case bytes.HasPrefix(data, []byte("PK\x03\x04")):
		files, err := unzip(data)
		if err != nil {
			return nil, err
		}
		if raw, ok := files["backup.json"]; ok {
			res.Format = "Car"
			return res, res.backup(raw, files)
		}
		tables := map[string][]row{}
		for name, raw := range files {
			if base := path.Base(name); strings.HasSuffix(base, ".csv") {
				if tables[strings.TrimSuffix(base, ".csv")], err = readCSV(raw, ','); err != nil {
					return nil, fmt.Errorf("%s: %w", base, err)
				}
			}
		}
		if tables["car"] == nil {
			return nil, errors.New("the archive has no car.csv: zip the whole CSV folder of Autu Mandu")
		}
		res.Format = "Autu Mandu"
		return res, res.autuMandu(tables, o)
	default:
		return res, res.trips(data, o)
	}
}

// ---------- reading files ----------

func unzip(data []byte) (map[string][]byte, error) {
	z, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
	if err != nil {
		return nil, err
	}
	out, left := map[string][]byte{}, int64(maxUnpacked)
	for _, f := range z.File {
		if f.FileInfo().IsDir() {
			continue
		}
		r, err := f.Open()
		if err != nil {
			return nil, err
		}
		raw, err := io.ReadAll(io.LimitReader(r, left+1))
		r.Close()
		if err != nil {
			return nil, err
		}
		if left -= int64(len(raw)); left < 0 {
			return nil, errors.New("the archive is too large")
		}
		out[f.Name] = raw
	}
	return out, nil
}

func readCSV(raw []byte, comma rune) ([]row, error) {
	r := csv.NewReader(bytes.NewReader(bytes.TrimPrefix(raw, []byte("\xef\xbb\xbf"))))
	r.Comma, r.FieldsPerRecord, r.LazyQuotes, r.TrimLeadingSpace = comma, -1, true, true
	lines, err := r.ReadAll()
	if err != nil {
		return nil, err
	}
	out := []row{}
	for i, l := range lines {
		if i == 0 {
			continue
		}
		v := row{}
		for k, name := range lines[0] {
			if k < len(l) {
				v[strings.TrimSpace(name)] = strings.TrimSpace(l[k])
			}
		}
		out = append(out, v)
	}
	return out, nil
}

func readSQLite(data []byte) (map[string][]row, error) {
	f, err := os.CreateTemp("", "import-*.db")
	if err != nil {
		return nil, err
	}
	defer os.Remove(f.Name())
	_, err = f.Write(data)
	if err := errors.Join(err, f.Close()); err != nil {
		return nil, err
	}
	db, err := sql.Open("sqlite", "file:"+f.Name()+"?mode=ro&immutable=1")
	if err != nil {
		return nil, err
	}
	defer db.Close()
	out := map[string][]row{}
	for _, t := range []string{"car", "fuel_type", "station", "tank", "refueling", "other_cost", "reminder", "tire_list", "tire_usage", "trip",
		"CarBudget", "Event", "TankList", "CostList", "CosttypeList", "StationList", "FueltypeList", "TireList", "TireUsage"} {
		var n int
		if err := db.QueryRow(`SELECT count(*) FROM sqlite_master WHERE type = 'table' AND name = ?`, t).Scan(&n); err != nil {
			return nil, fmt.Errorf("the database can't be read: %w", err)
		}
		if n == 0 {
			continue
		}
		if out[t], err = readTable(db, t); err != nil {
			return nil, fmt.Errorf("%s: %w", t, err)
		}
	}
	return out, nil
}

func readTable(db *sql.DB, table string) ([]row, error) {
	rows, err := db.Query(`SELECT * FROM "` + table + `" LIMIT 200000`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	cols, err := rows.Columns()
	if err != nil {
		return nil, err
	}
	out := []row{}
	for rows.Next() {
		values, targets := make([]any, len(cols)), make([]any, len(cols))
		for i := range values {
			targets[i] = &values[i]
		}
		if err := rows.Scan(targets...); err != nil {
			return nil, err
		}
		r := row{}
		for i, c := range cols {
			switch v := values[i].(type) {
			case nil:
			case float64:
				r[c] = strconv.FormatFloat(v, 'f', -1, 64)
			case []byte:
				r[c] = strings.TrimSpace(string(v))
			case time.Time:
				r[c] = v.Format("2006-01-02 15:04:05")
			default:
				r[c] = strings.TrimSpace(fmt.Sprint(v))
			}
		}
		out = append(out, r)
	}
	return out, rows.Err()
}

// ---------- building records ----------

// add keeps a valid record, and says what is wrong with others instead of failing.
func (res *Result) add(carID, id, kind string, v any) bool {
	raw, err := json.Marshal(v)
	if err == nil {
		err = car.Validate(kind, raw)
	}
	if err != nil {
		res.Skipped = append(res.Skipped, fmt.Sprintf("%s %s: %s", kind, label(raw), strings.ReplaceAll(err.Error(), "\n", "; ")))
		return false
	}
	var patch map[string]json.RawMessage
	json.Unmarshal(raw, &patch)
	res.Mutations = append(res.Mutations, store.Mutation{ID: "import-" + store.NewID(), CarID: carID, RecordID: id, Kind: kind, Patch: patch})
	res.Counts[kind]++
	return true
}

func label(raw []byte) string {
	var v struct{ Date, Title, Name, Route string }
	json.Unmarshal(raw, &v)
	return strings.TrimSpace(v.Date + " " + v.Title + v.Name + v.Route)
}

// when reads Autu Mandu's times: milliseconds in the database, ISO with an offset in CSV.
func when(s string, zone *time.Location, layout string) string {
	if s == "" {
		return ""
	}
	if ms, err := strconv.ParseInt(s, 10, 64); err == nil {
		return time.UnixMilli(ms).In(zone).Format(layout)
	}
	for _, l := range []string{"2006-01-02T15:04:05.000-0700", time.RFC3339Nano} {
		if t, err := time.Parse(l, s); err == nil { // its own offset is the local time
			return t.Format(layout)
		}
	}
	return ""
}

const (
	dateOnly = "2006-01-02"
	minutes  = "2006-01-02T15:04"
)

func (res *Result) autuMandu(t map[string][]row, o Options) error {
	date := func(s string) string { return when(s, o.Zone, dateOnly) }
	moment := func(s string) string { return when(s, o.Zone, minutes) }
	index := func(table string) map[string]row {
		m := map[string]row{}
		for _, r := range t[table] {
			m[r["_id"]] = r
		}
		return m
	}
	fuels, stations := index("fuel_type"), index("station")
	category := func(c string) string {
		switch c {
		case "diesel", "gas", "electricity", "additives":
			return c
		}
		return "gasoline"
	}
	cars := map[string]string{}
	optional := func(r row, k string) *int64 {
		if n := r.int(k); n > 0 {
			return &n
		}
		return nil
	}
	for _, r := range t["car"] {
		c := car.Car{Name: r["car__name"], Currency: o.Currency, DistanceUnit: "km", VolumeUnit: "l", InitialOdometer: r.int("initial_mileage"),
			PurchaseDate: date(r["purchase_date"]), PurchasePrice: r.minor("buying_price"), AmortizationMonths: int(r.int("buying_price_split_months")),
			SoldDate: date(r["suspended_since"]), NumTires: int(r.int("num_tires"))}
		if n, err := strconv.ParseInt(r["color"], 10, 64); err == nil {
			c.Color = fmt.Sprintf("#%06x", uint32(n)&0xffffff)
		}
		for _, k := range t["tank"] {
			if k["car_id"] == r["_id"] {
				c.Tanks = append(c.Tanks, car.Tank{ID: "t" + k["_id"], Name: named(k["tank__name"]), Category: category(k["fuel_category"]), Capacity: k.milli("capacity")})
			}
		}
		id := store.NewID()
		if res.add(id, id, car.KindCar, c) {
			cars[r["_id"]] = id
			res.Cars = append(res.Cars, c.Name)
		}
	}
	if len(cars) == 0 {
		return errors.New("no car could be read")
	}
	refuelings := map[string]string{}
	for _, r := range t["refueling"] {
		v := car.Refueling{Date: moment(r["date"]), Odometer: r.int("mileage"), Volume: r.milli("volume"), Total: r.minor("price"), Partial: r.bool("partial"),
			Note: r["note"], Fuel: named(fuels[r["fuel_type_id"]]["fuel_type__name"]), Category: category(fuels[r["fuel_type_id"]]["category"]),
			Station: named(stations[r["station_id"]]["station__name"])}
		if r.num("end_level") > 0 {
			from, to := int(r.int("start_level")), int(r.int("end_level"))
			v.StartLevel, v.EndLevel = &from, &to
		}
		if r.int("tank_id") > 0 {
			v.TankID = "t" + r["tank_id"]
		}
		if id := cars[r["car_id"]]; id != "" {
			refuelings[r["_id"]] = store.NewID()
			res.add(id, refuelings[r["_id"]], car.KindRefueling, v)
		}
	}
	for _, r := range t["other_cost"] {
		v := car.Cost{Title: r["title"], Date: date(r["date"]), Odometer: optional(r, "mileage"), Amount: r.minor("price"), Category: guessCategory(r["title"]),
			Recurrence: map[string]string{"1": "day", "2": "month", "3": "quarter", "4": "year"}[r["recurrence_interval"]],
			EndDate:    date(r["end_date"]), Note: r["note"], Split: r.bool("split_price")}
		if v.Recurrence != "" {
			v.Every = int(r.int("recurrence_multiplier"))
		}
		if id := cars[r["car_id"]]; id != "" {
			res.add(id, store.NewID(), car.KindCost, v)
		}
	}
	for _, r := range t["reminder"] {
		v := car.Reminder{Title: r["title"], AfterDistance: r.int("after_distance"), StartDate: date(r["start_date"]), StartOdometer: r.int("start_mileage"),
			SnoozedUntil: date(r["snoozed_until"]), Dismissed: r.bool("notification_dismissed")}
		if n := r["after_time_span_count"]; n != "" && n != "0" {
			v.AfterCount, v.AfterUnit = int(r.int("after_time_span_count")), map[string]string{"0": "day", "1": "month", "2": "year"}[r["after_time_span_unit"]]
			if v.AfterUnit == "" {
				v.AfterCount = 0
			}
		}
		if id := cars[r["car_id"]]; id != "" {
			res.add(id, store.NewID(), car.KindReminder, v)
		}
	}
	for _, r := range t["tire_list"] {
		v := car.Tires{Manufacturer: r["manufacturer"], Model: r["model"], Quantity: int(r.int("quantity")), BoughtDate: date(r["buy_date"]),
			Price: r.minor("price"), TrashedDate: date(r["trash_date"]), Note: r["note"]}
		for _, u := range t["tire_usage"] {
			if u["tire_id"] == r["_id"] {
				m := car.Mount{Date: date(u["date_mount"]), Odometer: u.int("distance_mount")}
				if off := date(u["date_umount"]); off != "" {
					n := u.int("distance_umount")
					m.OffDate, m.OffOdometer = off, &n
				}
				v.Mounts = append(v.Mounts, m)
			}
		}
		if id := cars[r["car_id"]]; id != "" {
			res.add(id, store.NewID(), car.KindTires, v)
		}
	}
	for _, r := range t["trip"] {
		v := car.Trip{Date: r["date"], DateEnd: r["date_end"], TimeStart: clock(r["time_start"]), TimeEnd: clock(r["time_end"]), Route: r["route_target"],
			Purpose: r["purpose"], Companies: r["companies_visited"], Driver: r["driver"], Occupants: int(r.int("occupants")), Cargo: r["cargo"],
			OdometerStart: r.int("km_start"), OdometerEnd: optional(r, "km_end"), Business: r.int("km_business"), Private: r.int("km_private"), Commute: r.int("km_home_work"),
			StartLat: r.coord("start_lat"), StartLon: r.coord("start_lon"), EndLat: r.coord("end_lat"), EndLon: r.coord("end_lon"),
			FuelVolume: r.milli("fuel_liters"), FuelCost: r.minor("fuel_cost"), OtherCost: r.minor("other_costs_amount"), OtherCostNote: r["other_costs_description"],
			RefuelingID: refuelings[r["refueling_id"]]}
		if v.Route == "" {
			v.Route = "?"
		}
		if id := cars[r["car_id"]]; id != "" {
			res.add(id, store.NewID(), car.KindTrip, v)
		}
	}
	return nil
}

// named drops the name Autu Mandu gives what the user didn't name.
func named(s string) string {
	if s == "Default" {
		return ""
	}
	return s
}

// clock cuts seconds off a time.
func clock(s string) string { return s[:min(5, len(s))] }

// guessCategory looks for well-known words, in English, Polish, German and Spanish.
func guessCategory(title string) string {
	title = strings.ToLower(title)
	for _, c := range []struct{ category, words string }{
		{"insurance", "insurance ubezpieczenie oc/ac polisa versicherung seguro"},
		{"inspection", "inspection przegląd przeglad tüv hauptuntersuchung itv"},
		{"tax", "tax podatek steuer impuesto"},
		{"parking", "parking garage garaż parken aparcamiento"},
		{"toll", "toll autostrada winieta vignette maut peaje"},
		{"wash", "wash myjnia wäsche lavado"},
		{"fine", "fine mandat strafzettel multa"},
	} {
		for w := range strings.FieldsSeq(c.words) {
			if strings.Contains(title, w) {
				return c.category
			}
		}
	}
	return "other"
}

func (res *Result) carBudget(t map[string][]row, o Options) error {
	index := func(table string) map[string]row {
		m := map[string]row{}
		for _, r := range t[table] {
			m[r["id"]] = r
		}
		return m
	}
	meta, events := row{}, index("Event")
	for _, r := range t["CarBudget"] {
		meta[r["id"]] = r["value"]
	}
	date := func(s string) string { return s[:min(10, len(s))] }
	c := car.Car{Name: strings.TrimSpace(meta["make"] + " " + meta["model"]), Make: meta["make"], Model: meta["model"], Plate: meta["licensePlate"],
		Currency: o.Currency, DistanceUnit: "km", VolumeUnit: "l", PurchasePrice: meta.minor("buyingprice"), NumTires: int(meta.int("nbtire"))}
	if c.Name == "" {
		c.Name = "CarBudget"
	}
	for _, e := range t["Event"] {
		if n := e.int("distance"); n > 0 && (c.InitialOdometer == 0 || n < c.InitialOdometer) {
			c.InitialOdometer = n
		}
	}
	id := store.NewID()
	if !res.add(id, id, car.KindCar, c) {
		return errors.New("the car could not be read: " + res.Skipped[0])
	}
	res.Cars = append(res.Cars, c.Name)
	fuels, stations, types := index("FueltypeList"), index("StationList"), index("CosttypeList")
	for _, r := range t["TankList"] {
		e, fuel := events[r["event"]], fuels[r["fueltype"]]["name"]
		category := "gasoline"
		if f := strings.ToLower(fuel); strings.Contains(f, "diesel") || strings.Contains(f, "gazole") {
			category = "diesel"
		} else if strings.Contains(f, "lpg") {
			category = "gas"
		}
		res.add(id, store.NewID(), car.KindRefueling, car.Refueling{Date: date(e["date"]), Odometer: e.int("distance"), Volume: r.milli("quantity"),
			Total: r.minor("price"), Partial: !r.bool("full"), Note: r["note"], Fuel: fuel, Category: category, Station: stations[r["station"]]["name"]})
	}
	for _, r := range t["CostList"] {
		e, title := events[r["event"]], types[r["costtype"]]["name"]
		if title == "" {
			title = "Cost"
		}
		v := car.Cost{Title: title, Date: date(e["date"]), Amount: r.minor("cost"), Category: guessCategory(title), Note: r["desc"]}
		if n := e.int("distance"); n > 0 {
			v.Odometer = &n
		}
		res.add(id, store.NewID(), car.KindCost, v)
	}
	for _, r := range t["TireList"] {
		v := car.Tires{Manufacturer: r["manufacturer"], Model: r["model"], Quantity: int(r.int("quantity")), BoughtDate: date(r["buydate"]),
			TrashedDate: date(r["trashdate"]), Price: r.minor("price"), Note: r["name"]}
		for _, u := range t["TireUsage"] {
			on, off := events[u["event_mount"]], events[u["event_umount"]]
			if u["tire"] != r["id"] || on == nil {
				continue
			}
			m := car.Mount{Date: date(on["date"]), Odometer: on.int("distance")}
			if off != nil {
				n := off.int("distance")
				m.OffDate, m.OffOdometer = date(off["date"]), &n
			}
			v.Mounts = append(v.Mounts, m)
		}
		res.add(id, store.NewID(), car.KindTires, v)
	}
	return nil
}

// trips reads a trip journal: Autu Mandu's CSV or the one of Škoda's app.
func (res *Result) trips(data []byte, o Options) error {
	head, _, _ := strings.Cut(string(data[:min(len(data), 2000)]), "\n")
	names := map[string]string{"date": "Date", "end": "Date End", "from": "Start Time", "to": "End Time", "route": "Route", "purpose": "Purpose", "start": "Km Start",
		"stop": "Km End", "business": "Business Km", "private": "Private Km", "commute": "Home-Work Km", "lat1": "Start Lat", "lon1": "Start Lon", "lat2": "End Lat", "lon2": "End Lon"}
	comma := ','
	res.Format = "trip journal"
	if strings.Contains(head, "Datum") && strings.Contains(head, ";") {
		comma, res.Format = ';', "Škoda trip journal"
		names = map[string]string{"date": "Datum", "end": "Datum Ende", "from": "Abfahrt", "to": "Ankunft", "route": "Fahrtstrecke", "purpose": "Fahrtzweck",
			"start": "km-Stand Anfang", "stop": "km-Stand Ende", "business": "geschäftlich", "private": "privat", "commute": "Wohnung/Arbeit"}
	} else if !strings.Contains(head, "Km Start") {
		return errors.New("this file is not one the app can read")
	}
	if o.Existing == nil {
		return errors.New("choose the car these trips belong to")
	}
	type key struct {
		date, time string
		odometer   int64
	}
	known := map[key]bool{}
	for _, t := range o.Existing.Trips {
		known[key{t.V.Date, t.V.TimeStart, t.V.OdometerStart}] = true
	}
	rows, err := readCSV(data, comma)
	if err != nil {
		return err
	}
	date := func(s string) string {
		if t, err := time.Parse("02.01.2006", s); err == nil {
			return t.Format(dateOnly)
		}
		return s
	}
	for _, r := range rows {
		get := func(k string) string { return r[names[k]] }
		v := car.Trip{Date: date(get("date")), DateEnd: date(get("end")), TimeStart: clock(get("from")), TimeEnd: clock(get("to")), Route: get("route"), Purpose: get("purpose"),
			OdometerStart: r.int(names["start"]), Business: r.int(names["business"]), Private: r.int(names["private"]), Commute: r.int(names["commute"]),
			StartLat: r.coord(names["lat1"]), StartLon: r.coord(names["lon1"]), EndLat: r.coord(names["lat2"]), EndLon: r.coord(names["lon2"])}
		if get("stop") != "" {
			n := r.int(names["stop"])
			v.OdometerEnd = &n
		}
		k := key{v.Date, v.TimeStart, v.OdometerStart}
		if known[k] {
			res.Counts["duplicates"]++
			continue
		}
		known[k] = true
		res.add(o.CarID, store.NewID(), car.KindTrip, v)
	}
	return nil
}
