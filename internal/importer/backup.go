package importer

import (
	"archive/zip"
	"encoding/csv"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"slices"
	"strconv"
	"strings"

	"github.com/KanarekLife/car/internal/car"
	"github.com/KanarekLife/car/internal/store"
)

// Backup is the content of backup.json. Attachments lie beside it in files/.
type Backup struct {
	Version int                `json:"version"`
	Records []car.Record       `json:"records"`
	Files   map[string]FileRef `json:"files"` // by "car/file"
}

// FileRef describes an attachment.
type FileRef struct {
	Name string `json:"name"`
	Mime string `json:"mime"`
}

// WriteBackup writes a zip that Read can restore, with a CSV per kind for spreadsheets.
func WriteBackup(w io.Writer, records []car.Record, file func(carID, id string) (store.File, error)) error {
	z := zip.NewWriter(w)
	b := Backup{Version: 1, Records: records, Files: map[string]FileRef{}}
	for _, r := range records {
		for _, id := range car.AttachmentIDs(r.Data) {
			key := r.CarID + "/" + id
			if _, ok := b.Files[key]; ok {
				continue
			}
			f, err := file(r.CarID, id)
			if err != nil {
				return err
			}
			b.Files[key] = FileRef{f.Name, f.Mime}
			out, err := z.Create("files/" + key)
			if err != nil {
				return err
			}
			if _, err := out.Write(f.Data); err != nil {
				return err
			}
		}
	}
	out, err := z.Create("backup.json")
	if err != nil {
		return err
	}
	e := json.NewEncoder(out)
	e.SetIndent("", " ")
	if err := e.Encode(b); err != nil {
		return err
	}
	for _, kind := range car.Kinds {
		if err := writeCSV(z, kind, records); err != nil {
			return err
		}
	}
	return z.Close()
}

func writeCSV(z *zip.Writer, kind string, records []car.Record) error {
	names := map[string]string{}
	var rows []map[string]json.RawMessage
	seen := map[string]bool{}
	columns := []string{"car", "id"}
	for _, r := range records {
		var v map[string]json.RawMessage
		if err := json.Unmarshal(r.Data, &v); err != nil {
			return err
		}
		if r.Kind == car.KindCar {
			var name string
			json.Unmarshal(v["name"], &name)
			names[r.ID] = name
		}
		if r.Kind != kind {
			continue
		}
		v["car"], v["id"] = json.RawMessage(strconv.Quote(r.CarID)), json.RawMessage(strconv.Quote(r.ID))
		rows = append(rows, v)
		for k := range v {
			seen[k] = true
		}
	}
	if len(rows) == 0 {
		return nil
	}
	delete(seen, "car")
	delete(seen, "id")
	rest := []string{}
	for k := range seen {
		rest = append(rest, k)
	}
	slices.Sort(rest)
	columns = append(columns, rest...)
	out, err := z.Create("csv/" + kind + ".csv")
	if err != nil {
		return err
	}
	c := csv.NewWriter(out)
	c.Write(columns)
	for _, r := range rows {
		line := make([]string, len(columns))
		for i, k := range columns {
			line[i] = cell(k, r[k])
		}
		if n := names[line[0]]; n != "" {
			line[0] = cell("name", json.RawMessage(strconv.Quote(n)))
		}
		c.Write(line)
	}
	c.Flush()
	return c.Error()
}

func cell(field string, raw json.RawMessage) string {
	if raw == nil {
		return ""
	}
	if n, err := strconv.ParseInt(string(raw), 10, 64); err == nil {
		switch {
		case slices.Contains(car.MoneyFields, field):
			return strconv.FormatFloat(float64(n)/100, 'f', 2, 64)
		case slices.Contains(car.VolumeFields, field):
			return strconv.FormatFloat(float64(n)/1000, 'f', 3, 64)
		}
		return string(raw)
	}
	var s string
	if json.Unmarshal(raw, &s) != nil {
		return string(raw)
	}
	if s != "" && strings.ContainsAny(s[:1], "=+-@\t\r") { // spreadsheets would run it as a formula
		return "'" + s
	}
	return s
}

// backup restores cars as new ones, so it can never overwrite anything.
func (res *Result) backup(raw []byte, files map[string][]byte) error {
	var b Backup
	if err := json.Unmarshal(raw, &b); err != nil {
		return fmt.Errorf("backup.json: %w", err)
	}
	if b.Version != 1 {
		return fmt.Errorf("this backup has version %d, which this server can't read", b.Version)
	}
	cars := map[string]string{}
	for _, r := range b.Records {
		if r.Kind == car.KindCar {
			cars[r.CarID] = store.NewID()
		}
	}
	for key, f := range b.Files {
		old, id, _ := strings.Cut(key, "/")
		if data, ok := files["files/"+key]; ok && cars[old] != "" && store.ValidID(id) {
			res.Files = append(res.Files, File{cars[old], id, store.File{Name: f.Name, Mime: f.Mime, Data: data}})
		}
	}
	slices.SortStableFunc(b.Records, func(x, y car.Record) int { // cars first
		return btoi(y.Kind == car.KindCar) - btoi(x.Kind == car.KindCar)
	})
	for _, r := range b.Records {
		id, rid := cars[r.CarID], r.ID
		if id == "" || !store.ValidID(rid) {
			res.Skipped = append(res.Skipped, r.Kind+" "+r.ID+": its car is not in the backup")
			continue
		}
		if r.Kind == car.KindCar {
			rid = id
		}
		if res.add(id, rid, r.Kind, r.Data) && r.Kind == car.KindCar {
			var c car.Car
			json.Unmarshal(r.Data, &c)
			res.Cars = append(res.Cars, c.Name)
		}
	}
	if len(res.Cars) == 0 {
		return errors.New("the backup has no car")
	}
	return nil
}

func btoi(b bool) int {
	if b {
		return 1
	}
	return 0
}
