// Package pdf makes the sale report: a car's history for a buyer.
package pdf

import (
	"cmp"
	"fmt"
	"io"
	"slices"
	"strings"

	"github.com/go-pdf/fpdf"
	"golang.org/x/image/font/gofont/gobold"
	"golang.org/x/image/font/gofont/goregular"

	"github.com/KanarekLife/car/internal/car"
)

// Options choose what a buyer gets to see.
type Options struct {
	Costs bool // amounts of money
	Fuel  bool // the list of refuelings
}

const (
	left  = 18.0
	width = 210 - 2*left
)

type doc struct {
	*fpdf.Fpdf
	unit, currency string
}

// Write writes the report as a PDF.
func Write(w io.Writer, d *car.Data, r *car.Report, o Options) error {
	p := doc{fpdf.New("P", "mm", "A4", ""), d.Car.DistanceUnit, d.Car.Currency}
	p.AddUTF8FontFromBytes("go", "", goregular.TTF)
	p.AddUTF8FontFromBytes("go", "B", gobold.TTF)
	p.SetMargins(left, 18, left)
	p.SetAutoPageBreak(true, 18)
	p.SetTitle(d.Car.Name, true)
	p.SetFooterFunc(func() {
		p.SetY(-12)
		p.font("", 8, 90)
		p.CellFormat(width, 5, fmt.Sprintf("%s, %s, page %d", d.Car.Name, r.Today, p.PageNo()), "", 0, "R", false, 0, "")
	})
	p.AddPage()
	p.sign(d, r)
	p.vehicle(d, r, o)
	p.services(d, o)
	p.tires(d, r)
	if len(r.Problems) > 0 {
		p.heading("Odometer readings out of order")
		for _, x := range r.Problems {
			p.line(fmt.Sprintf("%s: %s %s, after %s %s had been recorded", x.Date, group(x.Odometer), p.unit, group(x.Earlier), p.unit))
		}
	}
	p.odometer(d)
	if o.Fuel {
		p.fuel(d, r, o)
	}
	return p.Output(w)
}

func (p doc) font(style string, size float64, grey int) {
	p.SetFont("go", style, size)
	p.SetTextColor(grey, grey, grey)
}

// sign is the green board at the top.
func (p doc) sign(d *car.Data, r *car.Report) {
	p.SetFillColor(0, 96, 63)
	p.RoundedRect(left, 18, width, 34, 4, "1234", "F")
	p.SetDrawColor(255, 255, 255)
	p.SetLineWidth(0.8)
	p.RoundedRect(left+1.6, 19.6, width-3.2, 30.8, 3, "1234", "D")
	p.SetXY(left+8, 25)
	p.font("B", 22, 255)
	p.CellFormat(width-16, 10, d.Car.Name, "", 2, "L", false, 0, "")
	p.font("", 13, 255)
	p.CellFormat(width-16, 9, fmt.Sprintf("%s %s on %s", group(r.Odometer), p.unit, r.Today), "", 0, "L", false, 0, "")
	p.SetXY(left, 58)
}

func (p doc) heading(s string) {
	if p.GetY() > 250 {
		p.AddPage()
	}
	p.Ln(4)
	p.font("B", 13, 20)
	p.CellFormat(width, 8, s, "", 1, "L", false, 0, "")
}

func (p doc) line(s string) {
	p.font("", 9.5, 40)
	p.MultiCell(width, 5, s, "", "L", false)
}

func (p doc) fact(name, value string) {
	if value == "" || value == "0" {
		return
	}
	p.font("", 9.5, 90)
	p.CellFormat(48, 5.6, name, "", 0, "L", false, 0, "")
	p.font("", 9.5, 20)
	p.MultiCell(width-48, 5.6, value, "", "L", false)
}

func (p doc) vehicle(d *car.Data, r *car.Report, o Options) {
	c := d.Car
	p.fact("Make and model", strings.TrimSpace(c.Make+" "+c.Model))
	if c.Year > 0 {
		p.fact("Year", fmt.Sprint(c.Year))
	}
	p.fact("Registration", c.Plate)
	p.fact("VIN", c.VIN)
	if c.PurchaseDate != "" {
		p.fact("Owned since", fmt.Sprintf("%s, at %s %s", c.PurchaseDate, group(c.InitialOdometer), p.unit))
	}
	for _, s := range r.Consumption {
		if s.Average != nil {
			unit := map[string]string{"l": "l", "gal_us": "gal", "gal_uk": "gal"}[c.VolumeUnit]
			if s.Category == "electricity" {
				unit = "kWh"
			}
			p.fact("Average "+s.Category, fmt.Sprintf("%.1f %s/100 %s, over %d refuelings", *s.Average, unit, p.unit, len(s.Points)))
		}
	}
	if o.Costs {
		p.fact("Service and tyres", p.money(r.Totals.Costs["service"]+r.Totals.Costs["tires"]))
	}
}

func (p doc) services(d *car.Data, o Options) {
	p.heading("Service book")
	if len(d.Services) == 0 {
		p.line("No services recorded.")
	}
	for _, s := range slices.Backward(d.Services) {
		v := s.V
		if p.GetY() > 262 {
			p.AddPage()
		}
		p.SetDrawColor(200, 205, 200)
		p.SetLineWidth(0.2)
		p.Line(left, p.GetY()+1, left+width, p.GetY()+1)
		p.Ln(2.5)
		p.font("B", 10, 20)
		p.CellFormat(width-60, 5.5, v.Title, "", 0, "L", false, 0, "")
		p.font("", 9.5, 40)
		at := v.Date[:10]
		if v.Odometer != nil {
			at += ", " + group(*v.Odometer) + " " + p.unit
		}
		p.CellFormat(60, 5.5, at, "", 1, "R", false, 0, "")
		var more []string
		if v.Workshop != "" {
			more = append(more, v.Workshop)
		}
		for _, x := range v.Parts {
			t := x.Name
			if x.Quantity > 1 {
				t = fmt.Sprintf("%d × %s", x.Quantity, t)
			}
			if x.Number != "" {
				t += " (" + x.Number + ")"
			}
			more = append(more, t)
		}
		if v.WarrantyUntil != "" {
			more = append(more, "warranty until "+v.WarrantyUntil)
		}
		if o.Costs && v.Amount > 0 {
			more = append(more, p.money(v.Amount))
		}
		if len(more) > 0 {
			p.line(strings.Join(more, ", "))
		}
	}
}

func (p doc) tires(d *car.Data, r *car.Report) {
	if len(r.Tires) == 0 {
		return
	}
	p.heading("Tyres")
	for i, t := range r.Tires {
		v := d.Tires[i].V
		p.line(fmt.Sprintf("%s, %s, %d pieces, bought %s, driven %s %s, %s", t.Name, cmp.Or(t.Season, "season not given"), v.Quantity, v.BoughtDate, group(t.Distance), p.unit, t.State))
	}
}

// odometer lists the last reading of every month.
func (p doc) odometer(d *car.Data) {
	points := d.Points()
	if len(points) == 0 {
		return
	}
	p.heading("Odometer by month")
	var cells []string
	var top int64
	for i, x := range points {
		top = max(top, x.Odometer)
		if i+1 == len(points) || points[i+1].Date[:7] != x.Date[:7] {
			cells = append(cells, fmt.Sprintf("%s   %s", x.Date[:7], group(top)))
		}
	}
	p.font("", 9.5, 40)
	for i, c := range cells {
		end := 0
		if i%4 == 3 || i+1 == len(cells) {
			end = 1
		}
		p.CellFormat(width/4, 5.4, c, "", end, "L", false, 0, "")
	}
}

func (p doc) fuel(d *car.Data, r *car.Report, o Options) {
	p.heading("Refuelings")
	for _, s := range r.Consumption {
		for _, x := range slices.Backward(s.Points) {
			if x.Guessed {
				continue
			}
			t := fmt.Sprintf("%s, %s %s, %.2f of %s", x.Date[:10], group(x.Odometer), p.unit, float64(x.Volume)/1000, s.Category)
			if x.Consumption != nil {
				t += fmt.Sprintf(", %.1f per 100 %s", *x.Consumption, p.unit)
			}
			if o.Costs {
				t += ", " + p.money(x.Total)
			}
			p.line(t)
		}
	}
}

func (p doc) money(n int64) string {
	return fmt.Sprintf("%s.%02d %s", group(n/100), n%100, p.currency)
}

// group writes 148214 as 148 214.
func group(n int64) string {
	s := fmt.Sprint(n)
	for i := len(s) - 3; i > 0 && s[i-1] != '-'; i -= 3 {
		s = s[:i] + "\u00a0" + s[i:]
	}
	return s
}
