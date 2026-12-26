package car

import (
	"cmp"
	"encoding/json"
	"fmt"
	"slices"
	"time"
)

// Record is a record as stored.
type Record struct {
	ID    string          `json:"id"`
	CarID string          `json:"car_id"`
	Kind  string          `json:"kind"`
	Data  json.RawMessage `json:"data"`
}

// With is a record's data with its id.
type With[T any] struct {
	ID string
	V  T
}

// Data is everything about one car, each list in date order.
type Data struct {
	Car        Car
	Refuelings []With[Refueling]
	Costs      []With[Cost]
	Services   []With[Service]
	Tires      []With[Tires]
	Reminders  []With[Reminder]
	Trips      []With[Trip]
	Readings   []With[OdometerReading]
}

func add[T any](list *[]With[T], r Record) error {
	var v T
	if err := json.Unmarshal(r.Data, &v); err != nil {
		return fmt.Errorf("%s %s: %w", r.Kind, r.ID, err)
	}
	*list = append(*list, With[T]{r.ID, v})
	return nil
}

// Load sorts records (deleted ones left out by the caller) into Data.
func Load(records []Record) (*Data, error) {
	d := &Data{}
	for _, r := range records {
		var err error
		switch r.Kind {
		case KindCar:
			err = json.Unmarshal(r.Data, &d.Car)
		case KindRefueling:
			err = add(&d.Refuelings, r)
		case KindCost:
			err = add(&d.Costs, r)
		case KindService:
			err = add(&d.Services, r)
		case KindTires:
			err = add(&d.Tires, r)
		case KindReminder:
			err = add(&d.Reminders, r)
		case KindTrip:
			err = add(&d.Trips, r)
		case KindOdometer:
			err = add(&d.Readings, r)
		}
		if err != nil {
			return nil, err
		}
	}
	slices.SortFunc(d.Refuelings, func(a, b With[Refueling]) int {
		return cmp.Or(cmp.Compare(a.V.Date, b.V.Date), cmp.Compare(a.V.Odometer, b.V.Odometer), cmp.Compare(a.ID, b.ID))
	})
	slices.SortFunc(d.Costs, func(a, b With[Cost]) int { return cmp.Or(cmp.Compare(a.V.Date, b.V.Date), cmp.Compare(a.ID, b.ID)) })
	slices.SortFunc(d.Services, func(a, b With[Service]) int { return cmp.Or(cmp.Compare(a.V.Date, b.V.Date), cmp.Compare(a.ID, b.ID)) })
	slices.SortFunc(d.Tires, func(a, b With[Tires]) int {
		return cmp.Or(cmp.Compare(a.V.BoughtDate, b.V.BoughtDate), cmp.Compare(a.ID, b.ID))
	})
	slices.SortFunc(d.Reminders, func(a, b With[Reminder]) int { return cmp.Compare(a.ID, b.ID) })
	slices.SortFunc(d.Trips, func(a, b With[Trip]) int {
		return cmp.Or(cmp.Compare(a.V.Date, b.V.Date), cmp.Compare(a.V.OdometerStart, b.V.OdometerStart), cmp.Compare(a.ID, b.ID))
	})
	slices.SortFunc(d.Readings, func(a, b With[OdometerReading]) int {
		return cmp.Or(cmp.Compare(a.V.Date, b.V.Date), cmp.Compare(a.ID, b.ID))
	})
	return d, nil
}

// ---------- dates ----------

const layout = "2006-01-02"

func day(s string) string { return s[:min(10, len(s))] }

func parseDay(s string) time.Time {
	t, _ := time.Parse(layout, day(s))
	return t
}

func daysBetween(a, b string) int { return int(parseDay(b).Sub(parseDay(a)).Hours() / 24) }

func addDays(s string, n int) string { return parseDay(s).AddDate(0, 0, n).Format(layout) }

// addMonths keeps the day of the month, or takes the last one: 31 January + 1 = 28 February.
func addMonths(s string, n int) string {
	t := parseDay(s)
	first := time.Date(t.Year(), t.Month()+time.Month(n), 1, 0, 0, 0, 0, time.UTC)
	last := first.AddDate(0, 1, -1).Day()
	return first.AddDate(0, 0, min(t.Day(), last)-1).Format(layout)
}

func month(s string) string { return s[:min(7, len(s))] }

// ---------- odometer ----------

// Point is an odometer reading of any record.
type Point struct {
	Date     string `json:"date"`
	Odometer int64  `json:"odometer"`
}

// Points is every known reading in date order.
func (d *Data) Points() []Point {
	var p []Point
	add := func(date string, o int64) { p = append(p, Point{day(date), o}) }
	if d.Car.PurchaseDate != "" {
		add(d.Car.PurchaseDate, d.Car.InitialOdometer)
	}
	for _, r := range d.Refuelings {
		add(r.V.Date, r.V.Odometer)
	}
	for _, r := range d.Costs {
		if r.V.Odometer != nil {
			add(r.V.Date, *r.V.Odometer)
		}
	}
	for _, r := range d.Services {
		if r.V.Odometer != nil {
			add(r.V.Date, *r.V.Odometer)
		}
	}
	for _, r := range d.Tires {
		for _, m := range r.V.Mounts {
			add(m.Date, m.Odometer)
			if m.OffOdometer != nil {
				add(m.OffDate, *m.OffOdometer)
			}
		}
	}
	for _, r := range d.Trips {
		add(r.V.Date, r.V.OdometerStart)
		if r.V.OdometerEnd != nil {
			add(cmp.Or(r.V.DateEnd, r.V.Date), *r.V.OdometerEnd)
		}
	}
	for _, r := range d.Readings {
		add(r.V.Date, r.V.Odometer)
	}
	slices.SortFunc(p, func(a, b Point) int {
		return cmp.Or(cmp.Compare(a.Date, b.Date), cmp.Compare(a.Odometer, b.Odometer))
	})
	return p
}

// Odometer is the highest known reading.
func (d *Data) Odometer() int64 {
	o := d.Car.InitialOdometer
	for _, p := range d.Points() {
		o = max(o, p.Odometer)
	}
	return o
}

// rising drops readings lower than an earlier one, and all but the last of a day.
func rising(points []Point) []Point {
	var out []Point
	for _, p := range points {
		if n := len(out); n > 0 {
			if p.Odometer < out[n-1].Odometer {
				continue
			}
			if p.Date == out[n-1].Date {
				out[n-1] = p
				continue
			}
		}
		out = append(out, p)
	}
	return out
}

// odometerAt estimates the reading on a day, on a straight line between known ones.
func odometerAt(points []Point, date string) float64 {
	if len(points) == 0 {
		return 0
	}
	if date <= points[0].Date {
		return float64(points[0].Odometer)
	}
	for i := 1; i < len(points); i++ {
		a, b := points[i-1], points[i]
		if date <= b.Date {
			f := float64(daysBetween(a.Date, date)) / float64(daysBetween(a.Date, b.Date))
			return float64(a.Odometer) + f*float64(b.Odometer-a.Odometer)
		}
	}
	return float64(points[len(points)-1].Odometer)
}

// DistancePerDay is how much the car is driven, from the last year of readings.
func (d *Data) DistancePerDay(today string) float64 {
	p := rising(d.Points())
	if len(p) < 2 {
		return 0
	}
	last := p[len(p)-1]
	from := max(p[0].Date, addMonths(today, -12))
	if from >= last.Date {
		from = p[0].Date
	}
	return (float64(last.Odometer) - odometerAt(p, from)) / float64(daysBetween(from, last.Date))
}
