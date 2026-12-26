package importer

import (
	"archive/zip"
	"bytes"
	"database/sql"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/KanarekLife/car/internal/car"
	"github.com/KanarekLife/car/internal/store"
)

func warsaw() *time.Location { z, _ := time.LoadLocation("Europe/Warsaw"); return z }

func get[T any](t *testing.T, r *Result, kind string, n int) (v T) {
	t.Helper()
	for _, m := range r.Mutations {
		if m.Kind == kind {
			if n--; n < 0 {
				raw, _ := json.Marshal(m.Patch)
				if err := json.Unmarshal(raw, &v); err != nil {
					t.Fatal(err)
				}
				return v
			}
		}
	}
	t.Fatalf("no %s", kind)
	return v
}

func zipped(files map[string]string) []byte {
	var b bytes.Buffer
	z := zip.NewWriter(&b)
	for n, c := range files {
		w, _ := z.Create(n)
		w.Write([]byte(c))
	}
	z.Close()
	return b.Bytes()
}

func TestAutuManduCSV(t *testing.T) {
	r, err := Read(zipped(map[string]string{
		"CSV/car.csv":        "_id,car__name,color,initial_mileage,suspended_since,buying_price,buying_price_split_months,purchase_date,num_tires\n1,V60,-13092808,1000,,\"65,000.5\",0,2025-01-10T00:00:00.000+0100,4\n",
		"CSV/fuel_type.csv":  "_id,fuel_type__name,category\n1,ON,diesel\n",
		"CSV/station.csv":    "_id,station__name\n1,Orlen\n",
		"CSV/tank.csv":       "_id,car_id,fuel_category,tank__name,capacity,is_manually_set\n7,1,diesel,Main,60,true\n",
		"CSV/refueling.csv":  "_id,date,mileage,volume,price,partial,note,fuel_type_id,station_id,car_id,start_level,end_level,tank_id\n1,2025-02-01T23:30:00.000+0100,1500,42.61,267.95,false,,1,1,1,0,0,7\n2,2025-02-02T10:00:00.000+0100,1500,0,1,false,,1,1,1,0,0,7\n",
		"CSV/other_cost.csv": "_id,title,date,mileage,price,recurrence_interval,recurrence_multiplier,end_date,note,split_price,car_id\n1,Ubezpieczenie OC,2025-03-01T00:00:00.000+0100,,1980,4,1,,,true,1\n2,Sold rack,2025-03-01T00:00:00.000+0100,1600,-50,0,1,,,false,1\n",
		"CSV/reminder.csv":   "_id,title,after_time_span_unit,after_time_span_count,after_distance,start_date,start_mileage,notification_dismissed,snoozed_until,car_id\n1,Oil,2,1,15000,2025-01-10T00:00:00.000+0100,1000,false,,1\n",
		"CSV/tire_list.csv":  "_id,buy_date,trash_date,price,quantity,manufacturer,model,note,car_id\n3,2025-01-10T00:00:00.000+0100,,400,4,Nokian,WR,,1\n",
		"CSV/tire_usage.csv": "_id,distance_mount,date_mount,distance_umount,date_umount,tire_id\n1,1000,2025-01-10T00:00:00.000+0100,0,,3\n",
		"CSV/trip.csv":       "_id,car_id,refueling_id,date,time_start,route_target,km_start,km_end,km_business\n1,1,1,2025-02-03,08:30:00,A - B,1500,1600,100\n",
	}), Options{Currency: "PLN", Zone: warsaw()})
	if err != nil {
		t.Fatal(err)
	}
	if r.Format != "Autu Mandu" || len(r.Skipped) != 1 || r.Counts[car.KindRefueling] != 1 {
		t.Fatalf("%+v", r)
	}
	c := get[car.Car](t, r, car.KindCar, 0)
	if c.PurchasePrice != 6500050 || c.Color != "#383838" || c.Tanks[0].Capacity != 60000 || c.PurchaseDate != "2025-01-10" {
		t.Fatalf("%+v", c)
	}
	f := get[car.Refueling](t, r, car.KindRefueling, 0)
	if f.Date != "2025-02-01T23:30" || f.Volume != 42610 || f.Total != 26795 || f.Category != "diesel" || f.Station != "Orlen" || f.EndLevel != nil || f.TankID != "t7" {
		t.Fatalf("%+v", f)
	}
	k := get[car.Cost](t, r, car.KindCost, 0)
	if k.Category != "insurance" || k.Recurrence != "year" || !k.Split || k.Odometer != nil {
		t.Fatalf("%+v", k)
	}
	if m := get[car.Reminder](t, r, car.KindReminder, 0); m.AfterUnit != "year" || m.AfterCount != 1 || m.AfterDistance != 15000 {
		t.Fatalf("%+v", m)
	}
	if w := get[car.Tires](t, r, car.KindTires, 0); len(w.Mounts) != 1 || w.Mounts[0].OffOdometer != nil {
		t.Fatalf("%+v", w)
	}
	if p := get[car.Trip](t, r, car.KindTrip, 0); p.TimeStart != "08:30" || p.RefuelingID == "" || *p.OdometerEnd != 1600 {
		t.Fatalf("%+v", p)
	}
}

func database(t *testing.T, statements string) []byte {
	t.Helper()
	f := filepath.Join(t.TempDir(), "x.db")
	db, err := sql.Open("sqlite", f)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(statements); err != nil {
		t.Fatal(err)
	}
	db.Close()
	raw, err := os.ReadFile(f)
	if err != nil {
		t.Fatal(err)
	}
	return raw
}

func TestAutuManduDatabase(t *testing.T) {
	r, err := Read(database(t, `CREATE TABLE car (_id INTEGER, car__name TEXT, color INTEGER, initial_mileage INTEGER, buying_price REAL, suspended_since INTEGER);
		CREATE TABLE refueling (_id INTEGER, date INTEGER, mileage INTEGER, volume REAL, price REAL, partial INTEGER, car_id INTEGER, start_level REAL, end_level REAL);
		INSERT INTO car VALUES (1, 'EV', 0, 5, 0, NULL);
		INSERT INTO refueling VALUES (1, 1767222000000, 100, 30.5, 45.25, 1, 1, 20, 80);`), Options{Currency: "PLN", Zone: warsaw()})
	if err != nil {
		t.Fatal(err)
	}
	f := get[car.Refueling](t, r, car.KindRefueling, 0)
	if f.Date != "2026-01-01T00:00" || !f.Partial || *f.EndLevel != 80 || f.Total != 4525 {
		t.Fatalf("%+v", f)
	}
}

func TestCarBudget(t *testing.T) {
	r, err := Read(database(t, `CREATE TABLE CarBudget (id TEXT, value TEXT); CREATE TABLE Event (id INTEGER, date TEXT, distance INTEGER);
		CREATE TABLE TankList (event INTEGER, quantity REAL, price REAL, "full" INTEGER, note TEXT, station INTEGER, fueltype INTEGER);
		CREATE TABLE FueltypeList (id INTEGER, name TEXT);
		INSERT INTO CarBudget VALUES ('make', 'Fiat'), ('model', 'Panda'); INSERT INTO Event VALUES (1, '2024-05-06 00:00:00.00', 900);
		INSERT INTO TankList VALUES (1, 30, 200, 1, '', 0, 2); INSERT INTO FueltypeList VALUES (2, 'Diesel');`), Options{Currency: "EUR", Zone: time.UTC})
	if err != nil {
		t.Fatal(err)
	}
	if f := get[car.Refueling](t, r, car.KindRefueling, 0); f.Date != "2024-05-06" || f.Partial || f.Category != "diesel" || r.Cars[0] != "Fiat Panda" {
		t.Fatalf("%+v", f)
	}
}

func TestTrips(t *testing.T) {
	csv := []byte("Datum;Datum Ende;Abfahrt;Ankunft;Fahrtstrecke;Fahrtzweck;km-Stand Anfang;km-Stand Ende;geschäftlich;privat;Wohnung/Arbeit\n24.12.2026;24.12.2026;08:00;09:00;A;B;100;150;50;0;0\n")
	o := Options{CarID: "c", Existing: &car.Data{}}
	r, err := Read(csv, o)
	if err != nil {
		t.Fatal(err)
	}
	v := get[car.Trip](t, r, car.KindTrip, 0)
	if v.Date != "2026-12-24" || v.Business != 50 {
		t.Fatalf("%+v", v)
	}
	o.Existing.Trips = []car.With[car.Trip]{{ID: "x", V: v}}
	if r, _ = Read(csv, o); len(r.Mutations) != 0 || r.Counts["duplicates"] != 1 {
		t.Fatalf("%+v", r)
	}
	if _, err := Read([]byte("hello"), o); err == nil {
		t.Fatal("read nonsense")
	}
}

func TestBackupRoundTrip(t *testing.T) {
	records := []car.Record{
		{ID: "k", CarID: "c", Kind: car.KindCost, Data: json.RawMessage(`{"title":"=1+1","date":"2026-01-01","amount":12345,"category":"other","attachments":[{"id":"f","name":"a.pdf"}]}`)},
		{ID: "c", CarID: "c", Kind: car.KindCar, Data: json.RawMessage(`{"name":"V60","currency":"PLN","distance_unit":"km","volume_unit":"l","initial_odometer":1}`)},
	}
	var b bytes.Buffer
	if err := WriteBackup(&b, records, func(string, string) (store.File, error) {
		return store.File{Name: "a.pdf", Mime: "application/pdf", Data: []byte("x")}, nil
	}); err != nil {
		t.Fatal(err)
	}
	files, _ := unzip(b.Bytes())
	if got := string(files["csv/cost.csv"]); got != "car,id,amount,attachments,category,date,title\nV60,k,123.45,\"[{\"\"id\"\":\"\"f\"\",\"\"name\"\":\"\"a.pdf\"\"}]\",other,2026-01-01,'=1+1\n" {
		t.Fatalf("%q", got)
	}
	r, err := Read(b.Bytes(), Options{})
	if err != nil {
		t.Fatal(err)
	}
	if r.Mutations[0].Kind != car.KindCar || r.Mutations[0].CarID == "c" || r.Mutations[1].CarID != r.Mutations[0].CarID || string(r.Files[0].Data) != "x" {
		t.Fatalf("%+v", r)
	}
}

func TestAutuManduNames(t *testing.T) {
	r, err := Read(database(t, `CREATE TABLE car (_id INTEGER, car__name TEXT);
		CREATE TABLE fuel_type (_id INTEGER, fuel_type__name TEXT, category TEXT);
		CREATE TABLE station (_id INTEGER, station__name TEXT);
		CREATE TABLE refueling (_id INTEGER, date INTEGER, mileage INTEGER, volume REAL, price REAL, car_id INTEGER, fuel_type_id INTEGER, station_id INTEGER);
		INSERT INTO car VALUES (1, 'Test');
		INSERT INTO fuel_type VALUES (1, 'Default', 'Default');
		INSERT INTO station VALUES (1, 'Default'), (2, 'Shell - Centre ');
		INSERT INTO refueling VALUES (1, 1767222000000, 100, 30, 45, 1, 1, 1), (2, 1767322000000, 200, 30, 45, 1, 1, 2);`), Options{Currency: "PLN", Zone: warsaw()})
	if err != nil {
		t.Fatal(err)
	}
	for i, station := range []string{"", "Shell - Centre"} {
		if f := get[car.Refueling](t, r, car.KindRefueling, i); f.Station != station || f.Fuel != "" || f.Category != "gasoline" {
			t.Fatalf("%+v", f)
		}
	}
}
