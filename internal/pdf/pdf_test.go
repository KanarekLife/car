package pdf

import (
	"bytes"
	"encoding/json"
	"os"
	"testing"

	"github.com/KanarekLife/car/internal/car"
)

func TestWrite(t *testing.T) {
	raw, err := os.ReadFile("../../testdata/reports/petrol.json")
	if err != nil {
		t.Fatal(err)
	}
	var g struct{ Records []car.Record }
	json.Unmarshal(raw, &g)
	d, err := car.Load(g.Records)
	if err != nil {
		t.Fatal(err)
	}
	var b bytes.Buffer
	if err := Write(&b, d, d.Make("2026-12-26", car.Options{}), Options{Costs: true, Fuel: true}); err != nil {
		t.Fatal(err)
	}
	if !bytes.HasPrefix(b.Bytes(), []byte("%PDF-")) {
		t.Fatal("not a PDF")
	}
	if f := os.Getenv("PDF_OUT"); f != "" {
		os.WriteFile(f, b.Bytes(), 0o644)
	}
	if group(1234567) != "1\u00a0234\u00a0567" || group(12) != "12" {
		t.Fatal(group(1234567))
	}
}
