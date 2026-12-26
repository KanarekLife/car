package car

import (
	"encoding/json"
	"flag"
	"os"
	"path/filepath"
	"testing"
)

var update = flag.Bool("update", false, "write the expected reports")

type golden struct {
	Today   string          `json:"today"`
	Guess   bool            `json:"guess"`
	Records []Record        `json:"records"`
	Want    json.RawMessage `json:"want"`
}

// The same files are read by the Android app's tests (docs/adr/0002).
func TestReports(t *testing.T) {
	files, _ := filepath.Glob("../../testdata/reports/*.json")
	if len(files) == 0 {
		t.Fatal("no test files")
	}
	for _, f := range files {
		t.Run(filepath.Base(f), func(t *testing.T) {
			raw, err := os.ReadFile(f)
			if err != nil {
				t.Fatal(err)
			}
			var g golden
			if err := json.Unmarshal(raw, &g); err != nil {
				t.Fatal(err)
			}
			for _, r := range g.Records {
				if err := Validate(r.Kind, r.Data); err != nil {
					t.Errorf("%s: %v", r.ID, err)
				}
			}
			d, err := Load(g.Records)
			if err != nil {
				t.Fatal(err)
			}
			got, _ := json.Marshal(d.Make(g.Today, Options{Guess: g.Guess}))
			if *update {
				g.Want = got
				out, _ := json.MarshalIndent(g, "", " ")
				if err := os.WriteFile(f, append(out, '\n'), 0o644); err != nil {
					t.Fatal(err)
				}
				return
			}
			var want any
			json.Unmarshal(g.Want, &want)
			w, _ := json.Marshal(want)
			var gotAny any
			json.Unmarshal(got, &gotAny)
			if x, _ := json.Marshal(gotAny); string(x) != string(w) {
				t.Errorf("report differs\n got %s\nwant %s", x, w)
			}
		})
	}
}

func ptr[T any](v T) *T { return &v }

func fuel(date string, odometer, ml, total int64, partial bool) With[Refueling] {
	return With[Refueling]{date, Refueling{Date: date, Odometer: odometer, Volume: ml, Total: total, Partial: partial, Category: "gasoline"}}
}

func TestConsumptionWithPartial(t *testing.T) {
	d := &Data{Refuelings: []With[Refueling]{
		fuel("2026-01-01", 1000, 40_000, 24000, false),
		fuel("2026-01-10", 1300, 15_000, 9000, true),
		fuel("2026-01-20", 1800, 41_000, 24600, false),
	}}
	s := d.consumption(false)[0]
	if s.Points[1].Consumption != nil || *s.Points[2].Consumption != 7 { // 56 l over 800
		t.Fatalf("%+v", s.Points)
	}
}

func TestChargingWithLevels(t *testing.T) {
	d := &Data{Car: Car{Tanks: []Tank{{ID: "b", Category: "electricity", Capacity: 50_000}}}}
	c := func(date string, o, wh int64, from, to int) With[Refueling] {
		return With[Refueling]{date, Refueling{Date: date, Odometer: o, Volume: wh, Partial: true, Category: "electricity", StartLevel: &from, EndLevel: &to}}
	}
	d.Refuelings = []With[Refueling]{c("2026-01-01", 100, 20_000, 40, 80), c("2026-01-05", 300, 25_000, 10, 60)}
	// 25 kWh added and the battery ends 20 % (10 kWh) lower: 35 kWh over 200
	if got := *d.consumption(false)[0].Points[1].Consumption; got != 17.5 {
		t.Fatal(got)
	}
}

func TestGuessMissing(t *testing.T) {
	d := &Data{}
	for i := range int64(6) {
		d.Refuelings = append(d.Refuelings, fuel(addDays("2026-01-01", int(i)*10), 1000+i*600, 42_000, 25200, false))
	}
	last := fuel("2026-03-20", 4000+1200, 42_000, 25200, false) // one fill-up forgotten
	d.Refuelings = append(d.Refuelings, last)
	s := d.consumption(true)[0]
	g := s.Points[6]
	if !g.Guessed || g.Volume != 42_000 || *s.Points[7].Consumption != 7 || *s.Average != 7 {
		t.Fatalf("%+v", s)
	}
	if p := d.consumption(false)[0].Points; len(p) != 7 || *p[6].Consumption != 3.5 {
		t.Fatalf("%+v", p)
	}
}

func TestPayments(t *testing.T) {
	c := Cost{Date: "2026-01-31", Amount: 100, Recurrence: "month"}
	p := c.payments("2026-04-30")
	if len(p) != 4 || p[1].Date != "2026-02-28" || p[2].Date != "2026-03-31" || p[3].Date != "2026-04-30" {
		t.Fatalf("%+v", p)
	}
	c = Cost{Date: "2026-01-15", Amount: 1000, Recurrence: "year", Split: true}
	var sum int64
	for _, x := range c.payments("2026-12-31") {
		sum += x.Amount
	}
	if sum != 1000 {
		t.Fatal(sum)
	}
	if p := (Cost{Date: "2026-01-15", Amount: 5}).payments("2027-01-01"); len(p) != 1 {
		t.Fatalf("%+v", p)
	}
}

func TestDone(t *testing.T) {
	r := Reminder{AfterCount: 1, AfterUnit: "year", AfterDistance: 15000, DueDate: "2026-01-01", Dismissed: true}.Done("2026-02-01", 500)
	if r.StartDate != "2026-02-01" || r.StartOdometer != 500 || r.DueDate != "" || r.DoneDate != "" || r.Dismissed {
		t.Fatalf("%+v", r)
	}
	if r := (Reminder{DueDate: "2026-01-01"}).Done("2026-02-01", 5); r.DoneDate != "2026-02-01" {
		t.Fatalf("%+v", r)
	}
}

func TestValidate(t *testing.T) {
	for data, ok := range map[string]bool{
		`{"date":"2026-02-28T10:20","odometer":5,"volume":1000,"total":600,"category":"diesel"}`: true,
		`{"date":"2026-02-30","odometer":5,"volume":1000,"total":600,"category":"diesel"}`:       false,
		`{"date":"2026-02-28","odometer":5,"volume":0,"total":600,"category":"diesel"}`:          false,
		`{"date":"2026-02-28","odometer":5,"volume":1,"total":600,"category":"water"}`:           false,
		`{"date":"2026-02-28","odometer":5.5,"volume":1,"total":600,"category":"diesel"}`:        false,
		`{"date":"2026-02-28","odometer":5,"volume":1,"total":600,"category":"diesel","x":1}`:    false,
	} {
		if err := Validate(KindRefueling, json.RawMessage(data)); (err == nil) != ok {
			t.Errorf("%s: %v", data, err)
		}
	}
}
