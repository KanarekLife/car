// Package car is the domain: the records kept about a car and the reports made from them.
// It has no I/O. The Android app has the same calculations (docs/adr/0002).
package car

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"regexp"
	"slices"
	"strings"
	"time"
)

// Kinds of records.
const (
	KindCar       = "car"
	KindRefueling = "refueling"
	KindCost      = "cost"
	KindService   = "service"
	KindTires     = "tires"
	KindReminder  = "reminder"
	KindTrip      = "trip"
	KindOdometer  = "odometer"
)

// Kinds lists every kind.
var Kinds = []string{KindCar, KindRefueling, KindCost, KindService, KindTires, KindReminder, KindTrip, KindOdometer}

// FuelCategories are the kinds of energy; consumption is calculated separately for each.
var FuelCategories = []string{"gasoline", "diesel", "gas", "electricity", "additives"}

// CostCategories group costs that are not fuel, service or tyres.
var CostCategories = []string{"insurance", "tax", "inspection", "parking", "toll", "wash", "fine", "accessories", "other"}

// Tank is a fuel tank or a battery. Capacity is in thousandths (ml, Wh).
type Tank struct {
	ID       string `json:"id"`
	Name     string `json:"name,omitempty"`
	Category string `json:"category"`
	Capacity int64  `json:"capacity,omitempty"`
}

// Car is the vehicle. Dates are YYYY-MM-DD, money is in minor units.
type Car struct {
	Name               string `json:"name"`
	Make               string `json:"make,omitempty"`
	Model              string `json:"model,omitempty"`
	Year               int    `json:"year,omitempty"`
	Plate              string `json:"plate,omitempty"`
	VIN                string `json:"vin,omitempty"`
	Color              string `json:"color,omitempty"`
	Currency           string `json:"currency"`
	DistanceUnit       string `json:"distance_unit"`
	VolumeUnit         string `json:"volume_unit"`
	InitialOdometer    int64  `json:"initial_odometer"`
	PurchaseDate       string `json:"purchase_date,omitempty"`
	PurchasePrice      int64  `json:"purchase_price,omitempty"`
	AmortizationMonths int    `json:"amortization_months,omitempty"`
	CurrentValue       int64  `json:"current_value,omitempty"`
	CurrentValueDate   string `json:"current_value_date,omitempty"`
	SoldDate           string `json:"sold_date,omitempty"`
	SalePrice          int64  `json:"sale_price,omitempty"`
	NumTires           int    `json:"num_tires,omitempty"`
	Tanks              []Tank `json:"tanks,omitempty"`
	Note               string `json:"note,omitempty"`
}

// Attachment is a file uploaded for the car, such as an invoice.
type Attachment struct {
	ID   string `json:"id"`
	Name string `json:"name"`
}

// Refueling is a fill-up or a charge. Date may have a time (YYYY-MM-DDTHH:MM).
type Refueling struct {
	Date        string       `json:"date"`
	Odometer    int64        `json:"odometer"`
	Volume      int64        `json:"volume"`
	Total       int64        `json:"total"`
	Partial     bool         `json:"partial,omitempty"`
	Fuel        string       `json:"fuel,omitempty"`
	Category    string       `json:"category"`
	TankID      string       `json:"tank_id,omitempty"`
	StartLevel  *int         `json:"start_level,omitempty"`
	EndLevel    *int         `json:"end_level,omitempty"`
	Station     string       `json:"station,omitempty"`
	Lat         *float64     `json:"lat,omitempty"`
	Lon         *float64     `json:"lon,omitempty"`
	Note        string       `json:"note,omitempty"`
	Attachments []Attachment `json:"attachments,omitempty"`
}

// Cost is an expense, or an income when Amount is negative.
type Cost struct {
	Title       string       `json:"title"`
	Date        string       `json:"date"`
	Odometer    *int64       `json:"odometer,omitempty"`
	Amount      int64        `json:"amount"`
	Category    string       `json:"category"`
	Recurrence  string       `json:"recurrence,omitempty"` // "", day, month, quarter, year
	Every       int          `json:"every,omitempty"`      // every n of them, 0 = 1
	EndDate     string       `json:"end_date,omitempty"`
	Split       bool         `json:"split,omitempty"` // spread each payment over its period
	Note        string       `json:"note,omitempty"`
	Attachments []Attachment `json:"attachments,omitempty"`
}

// Part is something fitted during a service.
type Part struct {
	Name     string `json:"name"`
	Number   string `json:"number,omitempty"`
	Quantity int    `json:"quantity,omitempty"`
	Price    int64  `json:"price,omitempty"`
}

// Service is an entry of the service book.
type Service struct {
	Title            string       `json:"title"`
	Date             string       `json:"date"`
	Odometer         *int64       `json:"odometer,omitempty"`
	Amount           int64        `json:"amount,omitempty"`
	Workshop         string       `json:"workshop,omitempty"`
	Parts            []Part       `json:"parts,omitempty"`
	WarrantyUntil    string       `json:"warranty_until,omitempty"`
	WarrantyOdometer *int64       `json:"warranty_odometer,omitempty"`
	ReminderID       string       `json:"reminder_id,omitempty"`
	Note             string       `json:"note,omitempty"`
	Attachments      []Attachment `json:"attachments,omitempty"`
}

// Mount is a period a tyre set was on the car.
type Mount struct {
	Date        string `json:"date"`
	Odometer    int64  `json:"odometer"`
	OffDate     string `json:"off_date,omitempty"`
	OffOdometer *int64 `json:"off_odometer,omitempty"`
}

// Tires is a set of tyres.
type Tires struct {
	Manufacturer string  `json:"manufacturer"`
	Model        string  `json:"model,omitempty"`
	Season       string  `json:"season,omitempty"` // summer, winter, all
	Size         string  `json:"size,omitempty"`
	DOT          string  `json:"dot,omitempty"`
	Quantity     int     `json:"quantity"`
	BoughtDate   string  `json:"bought_date"`
	Price        int64   `json:"price,omitempty"`
	TrashedDate  string  `json:"trashed_date,omitempty"`
	Mounts       []Mount `json:"mounts,omitempty"`
	Note         string  `json:"note,omitempty"`
}

// Reminder is a deadline by time, distance or both, counted from Start*. DueDate is a
// fixed date instead of a time span.
type Reminder struct {
	Title         string `json:"title"`
	Type          string `json:"type,omitempty"` // service, inspection, insurance, tax, other
	AfterCount    int    `json:"after_count,omitempty"`
	AfterUnit     string `json:"after_unit,omitempty"` // day, month, year
	AfterDistance int64  `json:"after_distance,omitempty"`
	DueDate       string `json:"due_date,omitempty"`
	StartDate     string `json:"start_date"`
	StartOdometer int64  `json:"start_odometer"`
	SnoozedUntil  string `json:"snoozed_until,omitempty"`
	Dismissed     bool   `json:"dismissed,omitempty"` // no more notifications until done
	DoneDate      string `json:"done_date,omitempty"` // a one-off deadline that is over
	Note          string `json:"note,omitempty"`
}

// Trip is an entry of the trip journal.
type Trip struct {
	Date          string   `json:"date"`
	DateEnd       string   `json:"date_end,omitempty"`
	TimeStart     string   `json:"time_start,omitempty"`
	TimeEnd       string   `json:"time_end,omitempty"`
	Route         string   `json:"route"`
	Purpose       string   `json:"purpose,omitempty"`
	Companies     string   `json:"companies,omitempty"`
	Driver        string   `json:"driver,omitempty"`
	Occupants     int      `json:"occupants,omitempty"`
	Cargo         string   `json:"cargo,omitempty"`
	OdometerStart int64    `json:"odometer_start"`
	OdometerEnd   *int64   `json:"odometer_end,omitempty"` // none while on the way
	Business      int64    `json:"business,omitempty"`
	Private       int64    `json:"private,omitempty"`
	Commute       int64    `json:"commute,omitempty"`
	StartLat      *float64 `json:"start_lat,omitempty"`
	StartLon      *float64 `json:"start_lon,omitempty"`
	EndLat        *float64 `json:"end_lat,omitempty"`
	EndLon        *float64 `json:"end_lon,omitempty"`
	FuelVolume    int64    `json:"fuel_volume,omitempty"`
	FuelCost      int64    `json:"fuel_cost,omitempty"`
	OtherCost     int64    `json:"other_cost,omitempty"`
	OtherCostNote string   `json:"other_cost_note,omitempty"`
	RefuelingID   string   `json:"refueling_id,omitempty"`
	Note          string   `json:"note,omitempty"`
}

// OdometerReading is a reading on its own.
type OdometerReading struct {
	Date     string `json:"date"`
	Odometer int64  `json:"odometer"`
	Note     string `json:"note,omitempty"`
}

// ---------- validation ----------

const (
	maxText     = 200
	maxNote     = 10_000
	maxAmount   = 100_000_000_000 // 1 billion in major units
	maxOdometer = 10_000_000
	maxList     = 200
)

var (
	dateRE     = regexp.MustCompile(`^\d{4}-\d\d-\d\d$`)
	dateTimeRE = regexp.MustCompile(`^\d{4}-\d\d-\d\d(T\d\d:\d\d)?$`)
	timeRE     = regexp.MustCompile(`^([01]\d|2[0-3]):[0-5]\d$`)
	currencyRE = regexp.MustCompile(`^[A-Z]{3}$`)
	colorRE    = regexp.MustCompile(`^#[0-9a-fA-F]{6}$`)
)

type checker struct{ errs []error }

func (c *checker) bad(field, format string, a ...any) {
	c.errs = append(c.errs, fmt.Errorf("%s "+format, append([]any{field}, a...)...))
}
func (c *checker) text(field, v string, required bool) {
	if required && strings.TrimSpace(v) == "" {
		c.bad(field, "is missing")
	}
	limit := maxText
	if field == "note" {
		limit = maxNote
	}
	if len([]rune(v)) > limit {
		c.bad(field, "is longer than %d characters", limit)
	}
}
func (c *checker) date(field, v string, required, withTime bool) {
	if v == "" {
		if required {
			c.bad(field, "is missing")
		}
		return
	}
	re, layout := dateRE, "2006-01-02"
	if withTime {
		re = dateTimeRE
		if len(v) > 10 {
			layout = "2006-01-02T15:04"
		}
	}
	if !re.MatchString(v) {
		c.bad(field, "must look like 2026-12-31")
		return
	}
	if t, err := time.Parse(layout, v); err != nil || t.Year() < 1900 || t.Year() > 2200 {
		c.bad(field, "is not a real date")
	}
}
func (c *checker) between(field string, v, lo, hi int64) {
	if v < lo || v > hi {
		c.bad(field, "must be between %d and %d", lo, hi)
	}
}
func (c *checker) odometer(field string, v *int64) {
	if v != nil {
		c.between(field, *v, 0, maxOdometer)
	}
}
func (c *checker) one(field, v string, of ...string) {
	if !slices.Contains(of, v) {
		c.bad(field, "must be one of %s", strings.Join(of, ", "))
	}
}
func (c *checker) coord(field string, v *float64, limit float64) {
	if v != nil && !(*v >= -limit && *v <= limit) {
		c.bad(field, "is not a coordinate")
	}
}
func (c *checker) files(v []Attachment) {
	for _, f := range v {
		c.text("attachments.id", f.ID, true)
		c.text("attachments.name", f.Name, true)
	}
	if len(v) > 20 {
		c.bad("attachments", "can be at most 20")
	}
}
func (c *checker) order(field, from, to string) {
	if from != "" && to != "" && day(to) < day(from) {
		c.bad(field, "is before the start")
	}
}

func (v *Car) check(c *checker) {
	c.text("name", v.Name, true)
	for f, s := range map[string]string{"make": v.Make, "model": v.Model, "plate": v.Plate, "vin": v.VIN} {
		c.text(f, s, false)
	}
	c.text("note", v.Note, false)
	if !currencyRE.MatchString(v.Currency) {
		c.bad("currency", "must be a 3-letter code such as PLN")
	}
	c.one("distance_unit", v.DistanceUnit, "km", "mi")
	c.one("volume_unit", v.VolumeUnit, "l", "gal_us", "gal_uk")
	if v.Color != "" && !colorRE.MatchString(v.Color) {
		c.bad("color", "must look like #1a2b3c")
	}
	if v.Year != 0 {
		c.between("year", int64(v.Year), 1880, 2200)
	}
	c.between("initial_odometer", v.InitialOdometer, 0, maxOdometer)
	c.date("purchase_date", v.PurchaseDate, false, false)
	c.date("current_value_date", v.CurrentValueDate, false, false)
	c.date("sold_date", v.SoldDate, false, false)
	c.order("sold_date", v.PurchaseDate, v.SoldDate)
	c.between("purchase_price", v.PurchasePrice, 0, maxAmount)
	c.between("current_value", v.CurrentValue, 0, maxAmount)
	c.between("sale_price", v.SalePrice, 0, maxAmount)
	c.between("amortization_months", int64(v.AmortizationMonths), 0, 600)
	c.between("num_tires", int64(v.NumTires), 0, 40)
	if len(v.Tanks) > 10 {
		c.bad("tanks", "can be at most 10")
	}
	seen := map[string]bool{}
	for _, t := range v.Tanks {
		if t.ID == "" || seen[t.ID] {
			c.bad("tanks", "need different ids")
		}
		seen[t.ID] = true
		c.one("tanks.category", t.Category, FuelCategories...)
		c.between("tanks.capacity", t.Capacity, 0, 10_000_000)
	}
}

func (v *Refueling) check(c *checker) {
	c.date("date", v.Date, true, true)
	c.between("odometer", v.Odometer, 0, maxOdometer)
	c.between("volume", v.Volume, 1, 10_000_000)
	c.between("total", v.Total, 0, maxAmount)
	c.one("category", v.Category, FuelCategories...)
	c.text("fuel", v.Fuel, false)
	c.text("station", v.Station, false)
	c.text("note", v.Note, false)
	for f, l := range map[string]*int{"start_level": v.StartLevel, "end_level": v.EndLevel} {
		if l != nil {
			c.between(f, int64(*l), 0, 100)
		}
	}
	c.coord("lat", v.Lat, 90)
	c.coord("lon", v.Lon, 180)
	c.files(v.Attachments)
}

func (v *Cost) check(c *checker) {
	c.text("title", v.Title, true)
	c.date("date", v.Date, true, true)
	c.odometer("odometer", v.Odometer)
	c.between("amount", v.Amount, -maxAmount, maxAmount)
	c.one("category", v.Category, CostCategories...)
	c.one("recurrence", v.Recurrence, "", "day", "month", "quarter", "year")
	c.between("every", int64(v.Every), 0, 1000)
	c.date("end_date", v.EndDate, false, false)
	c.order("end_date", v.Date, v.EndDate)
	c.text("note", v.Note, false)
	c.files(v.Attachments)
}

func (v *Service) check(c *checker) {
	c.text("title", v.Title, true)
	c.date("date", v.Date, true, true)
	c.odometer("odometer", v.Odometer)
	c.between("amount", v.Amount, 0, maxAmount)
	c.text("workshop", v.Workshop, false)
	c.date("warranty_until", v.WarrantyUntil, false, false)
	c.odometer("warranty_odometer", v.WarrantyOdometer)
	c.text("note", v.Note, false)
	if len(v.Parts) > maxList {
		c.bad("parts", "can be at most %d", maxList)
	}
	for _, p := range v.Parts {
		c.text("parts.name", p.Name, true)
		c.text("parts.number", p.Number, false)
		c.between("parts.quantity", int64(p.Quantity), 0, 10_000)
		c.between("parts.price", p.Price, 0, maxAmount)
	}
	c.files(v.Attachments)
}

func (v *Tires) check(c *checker) {
	c.text("manufacturer", v.Manufacturer, true)
	for f, s := range map[string]string{"model": v.Model, "size": v.Size, "dot": v.DOT} {
		c.text(f, s, false)
	}
	c.one("season", v.Season, "", "summer", "winter", "all")
	c.between("quantity", int64(v.Quantity), 1, 40)
	c.date("bought_date", v.BoughtDate, true, false)
	c.date("trashed_date", v.TrashedDate, false, false)
	c.order("trashed_date", v.BoughtDate, v.TrashedDate)
	c.between("price", v.Price, 0, maxAmount)
	c.text("note", v.Note, false)
	if len(v.Mounts) > maxList {
		c.bad("mounts", "can be at most %d", maxList)
	}
	for _, m := range v.Mounts {
		c.date("mounts.date", m.Date, true, false)
		c.date("mounts.off_date", m.OffDate, false, false)
		c.order("mounts.off_date", m.Date, m.OffDate)
		c.between("mounts.odometer", m.Odometer, 0, maxOdometer)
		c.odometer("mounts.off_odometer", m.OffOdometer)
		if m.OffOdometer != nil && *m.OffOdometer < m.Odometer {
			c.bad("mounts.off_odometer", "is less than when mounted")
		}
		if (m.OffDate == "") != (m.OffOdometer == nil) {
			c.bad("mounts", "need both a date and an odometer when taken off")
		}
	}
}

func (v *Reminder) check(c *checker) {
	c.text("title", v.Title, true)
	c.one("type", v.Type, "", "service", "inspection", "insurance", "tax", "other")
	c.one("after_unit", v.AfterUnit, "", "day", "month", "year")
	c.between("after_count", int64(v.AfterCount), 0, 10_000)
	c.between("after_distance", v.AfterDistance, 0, maxOdometer)
	c.date("due_date", v.DueDate, false, false)
	c.date("start_date", v.StartDate, true, false)
	c.date("snoozed_until", v.SnoozedUntil, false, false)
	c.date("done_date", v.DoneDate, false, false)
	c.between("start_odometer", v.StartOdometer, 0, maxOdometer)
	if (v.AfterCount > 0) != (v.AfterUnit != "") {
		c.bad("after_count", "needs after_unit, and the other way round")
	}
	if v.AfterCount == 0 && v.AfterDistance == 0 && v.DueDate == "" {
		c.bad("due_date", "is missing: set a date, a time span or a distance")
	}
	c.text("note", v.Note, false)
}

func (v *Trip) check(c *checker) {
	c.date("date", v.Date, true, false)
	c.date("date_end", v.DateEnd, false, false)
	c.order("date_end", v.Date, v.DateEnd)
	for f, s := range map[string]string{"time_start": v.TimeStart, "time_end": v.TimeEnd} {
		if s != "" && !timeRE.MatchString(s) {
			c.bad(f, "must look like 08:30")
		}
	}
	c.text("route", v.Route, true)
	for f, s := range map[string]string{"purpose": v.Purpose, "companies": v.Companies, "driver": v.Driver, "cargo": v.Cargo, "other_cost_note": v.OtherCostNote, "note": v.Note} {
		c.text(f, s, false)
	}
	c.between("occupants", int64(v.Occupants), 0, 100)
	c.between("odometer_start", v.OdometerStart, 0, maxOdometer)
	c.odometer("odometer_end", v.OdometerEnd)
	if v.OdometerEnd != nil && *v.OdometerEnd < v.OdometerStart {
		c.bad("odometer_end", "is less than the start")
	}
	for f, n := range map[string]int64{"business": v.Business, "private": v.Private, "commute": v.Commute} {
		c.between(f, n, 0, maxOdometer)
	}
	for f, n := range map[string]int64{"fuel_volume": v.FuelVolume, "fuel_cost": v.FuelCost, "other_cost": v.OtherCost} {
		c.between(f, n, 0, maxAmount)
	}
	c.coord("start_lat", v.StartLat, 90)
	c.coord("end_lat", v.EndLat, 90)
	c.coord("start_lon", v.StartLon, 180)
	c.coord("end_lon", v.EndLon, 180)
}

func (v *OdometerReading) check(c *checker) {
	c.date("date", v.Date, true, true)
	c.between("odometer", v.Odometer, 0, maxOdometer)
	c.text("note", v.Note, false)
}

type checked interface{ check(*checker) }

func newData(kind string) checked {
	switch kind {
	case KindCar:
		return &Car{}
	case KindRefueling:
		return &Refueling{}
	case KindCost:
		return &Cost{}
	case KindService:
		return &Service{}
	case KindTires:
		return &Tires{}
	case KindReminder:
		return &Reminder{}
	case KindTrip:
		return &Trip{}
	case KindOdometer:
		return &OdometerReading{}
	}
	return nil
}

// Validate checks the data of a record of this kind. Unknown fields are errors.
func Validate(kind string, data json.RawMessage) error {
	v := newData(kind)
	if v == nil {
		return fmt.Errorf("unknown kind %q", kind)
	}
	d := json.NewDecoder(bytes.NewReader(data))
	d.DisallowUnknownFields()
	if err := d.Decode(v); err != nil {
		var te *json.UnmarshalTypeError
		if errors.As(err, &te) {
			return fmt.Errorf("%s must be a %s", te.Field, te.Type)
		}
		return errors.New(strings.TrimPrefix(err.Error(), "json: "))
	}
	c := &checker{}
	v.check(c)
	return errors.Join(c.errs...)
}

// AttachmentIDs are the files a record refers to.
func AttachmentIDs(data json.RawMessage) []string {
	var v struct {
		Attachments []Attachment `json:"attachments"`
	}
	_ = json.Unmarshal(data, &v)
	ids := []string{}
	for _, a := range v.Attachments {
		if !slices.Contains(ids, a.ID) {
			ids = append(ids, a.ID)
		}
	}
	return ids
}
