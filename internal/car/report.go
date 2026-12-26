package car

import (
	"cmp"
	"math"
	"slices"
	"strings"
)

// Report is everything the overview and report pages show. Volumes and money are in the
// units of the records; consumption is per 100 distance units.
type Report struct {
	Today       string            `json:"today"`
	Odometer    int64             `json:"odometer"`
	PerDay      float64           `json:"distance_per_day"`
	Deadlines   []Deadline        `json:"deadlines"`
	Consumption []FuelSeries      `json:"consumption"`
	Months      []Month           `json:"months"`
	Totals      Totals            `json:"totals"`
	Year        Totals            `json:"year"` // this calendar year
	Trips       TripReport        `json:"trips"`
	Tires       []TireUse         `json:"tires"`
	Insights    Insights          `json:"insights"`
	Problems    []OdometerProblem `json:"problems"`
}

// Options are the user's choices that change a report.
type Options struct {
	Guess bool // estimate refuelings that were not recorded
}

// Make calculates the report for a day (YYYY-MM-DD).
func (d *Data) Make(today string, o Options) *Report {
	r := &Report{Today: today, Odometer: d.Odometer(), PerDay: round2(d.DistancePerDay(today))}
	r.Consumption = d.consumption(o.Guess)
	r.Deadlines = d.deadlines(today)
	expenses := d.Expenses(today, r.Consumption)
	r.Months = d.months(today, expenses)
	r.Totals = d.totals(d.firstDay(today), d.lastDay(today), expenses)
	r.Year = d.totals(max(d.firstDay(today), today[:4]+"-01-01"), d.lastDay(today), expenses)
	r.Trips = d.trips()
	r.Tires = d.tires(today)
	r.Insights = d.insights(today, r)
	r.Problems = d.problems()
	return r
}

func round2(f float64) float64 { return math.Round(f*100) / 100 }
func roundInt(f float64) int64 { return int64(math.Round(f)) }

// firstDay is when the records start; lastDay is today, or when the car was sold.
func (d *Data) firstDay(today string) string {
	first := cmp.Or(d.Car.PurchaseDate, today)
	for _, p := range d.Points() {
		first = min(first, p.Date)
	}
	for _, c := range d.Costs {
		first = min(first, day(c.V.Date))
	}
	for _, s := range d.Services {
		first = min(first, day(s.V.Date))
	}
	for _, t := range d.Tires {
		first = min(first, t.V.BoughtDate)
	}
	return first
}

func (d *Data) lastDay(today string) string {
	if d.Car.SoldDate != "" {
		return min(d.Car.SoldDate, today)
	}
	return today
}

// ---------- consumption ----------

// FuelPoint is one refueling. Consumption is nil when it can't be known: partial fills,
// and the first full one.
type FuelPoint struct {
	ID          string   `json:"id"` // empty for an estimated refueling
	Date        string   `json:"date"`
	Odometer    int64    `json:"odometer"`
	Distance    int64    `json:"distance"` // since the refueling before
	Volume      int64    `json:"volume"`
	Total       int64    `json:"total"`
	UnitPrice   float64  `json:"unit_price"` // major units per volume unit
	Consumption *float64 `json:"consumption"`
	Guessed     bool     `json:"guessed,omitempty"`
}

// FuelSeries is the refuelings of one category of fuel.
type FuelSeries struct {
	Category string      `json:"category"`
	Points   []FuelPoint `json:"points"`
	Average  *float64    `json:"average"` // over the whole distance, not a mean of the points
	Lowest   *float64    `json:"lowest"`
	Highest  *float64    `json:"highest"`
	Last     *float64    `json:"last"`
}

const missingBelow = 0.75 // of the usual consumption: a refueling was probably not recorded

func (d *Data) consumption(guess bool) []FuelSeries {
	out := []FuelSeries{}
	for _, category := range FuelCategories {
		var list []With[Refueling]
		for _, r := range d.Refuelings {
			if r.V.Category == category {
				list = append(list, r)
			}
		}
		if len(list) == 0 {
			continue
		}
		s := FuelSeries{Category: category, Points: []FuelPoint{}}
		if category == "additives" { // bought, not burned: prices only
			for _, r := range list {
				s.Points = append(s.Points, point(r))
			}
		} else {
			d.measure(&s, list, guess)
		}
		out = append(out, s)
	}
	return out
}

func point(r With[Refueling]) FuelPoint {
	return FuelPoint{ID: r.ID, Date: r.V.Date, Odometer: r.V.Odometer, Volume: r.V.Volume, Total: r.V.Total,
		UnitPrice: math.Round(float64(r.V.Total)*10_000/float64(r.V.Volume)) / 1000}
}

// interval is the distance between two moments the tank's content was known.
type interval struct {
	end      int // index of the refueling at its end
	from, to int64
	used     float64 // in thousandths
}

func (v interval) consumption() float64 { return v.used / 10 / float64(v.to-v.from) }

func (d *Data) measure(s *FuelSeries, list []With[Refueling], guess bool) {
	capacity := func(r Refueling) float64 {
		for _, t := range d.Car.Tanks {
			if t.ID == r.TankID || r.TankID == "" && t.Category == r.Category {
				return float64(t.Capacity)
			}
		}
		return 0
	}
	// missing is what was not in the tank after a refueling: 0 when full, unknown (-1) for a
	// partial one unless its end level and the tank's capacity are recorded.
	missing := func(r Refueling) float64 {
		switch c := capacity(r); {
		case r.EndLevel != nil && c > 0:
			return c * float64(100-*r.EndLevel) / 100
		case !r.Partial:
			return 0
		}
		return -1
	}
	var intervals []interval
	known, before, volume := -1, 0.0, 0.0
	for i, r := range list {
		volume += float64(r.V.Volume)
		m := missing(r.V)
		if m < 0 {
			continue
		}
		if known >= 0 && r.V.Odometer > list[known].V.Odometer {
			// used = what was added, plus the drop in the tank's content
			if used := volume + m - before; used > 0 {
				intervals = append(intervals, interval{i, list[known].V.Odometer, r.V.Odometer, used})
			}
		}
		known, before, volume = i, m, 0
	}
	guessed := map[int]interval{} // by the end refueling
	usual := median(intervals)
	if guess && len(intervals) >= 4 {
		for k, v := range intervals {
			if v.consumption() < usual*missingBelow {
				guessed[v.end] = v
				intervals[k].used = usual * 10 * float64(v.to-v.from)
			}
		}
	}
	byEnd := map[int]float64{}
	var used, distance float64
	for _, v := range intervals {
		c := round2(v.consumption())
		byEnd[v.end] = c
		used += v.used
		distance += float64(v.to - v.from)
		if s.Lowest == nil || c < *s.Lowest {
			s.Lowest = &c
		}
		if s.Highest == nil || c > *s.Highest {
			s.Highest = &c
		}
		s.Last = &c
	}
	if distance > 0 {
		avg := round2(used / 10 / distance)
		s.Average = &avg
	}
	for i, r := range list {
		p := point(r)
		if v, ok := guessed[i]; ok {
			s.Points = append(s.Points, estimate(v, usual, list[i-1].V, r.V, p.UnitPrice))
		}
		if n := len(s.Points); n > 0 {
			p.Distance = p.Odometer - s.Points[n-1].Odometer
		}
		if c, ok := byEnd[i]; ok {
			p.Consumption = &c
		}
		s.Points = append(s.Points, p)
	}
}

// estimate is one refueling standing in for those missing before cur.
func estimate(v interval, usual float64, prev, cur Refueling, unitPrice float64) FuelPoint {
	volume := usual*10*float64(v.to-v.from) - v.used
	half := addDays(prev.Date, daysBetween(prev.Date, cur.Date)/2)
	return FuelPoint{Date: half, Odometer: (prev.Odometer + cur.Odometer) / 2, Distance: (cur.Odometer - prev.Odometer) / 2,
		Volume: roundInt(volume), Total: roundInt(volume * unitPrice / 10), UnitPrice: unitPrice, Guessed: true}
}

func median(v []interval) float64 {
	if len(v) == 0 {
		return 0
	}
	c := make([]float64, len(v))
	for i := range v {
		c[i] = v[i].consumption()
	}
	slices.Sort(c)
	if n := len(c); n%2 == 0 {
		return (c[n/2-1] + c[n/2]) / 2
	}
	return c[len(c)/2]
}

// ---------- money ----------

// Expense is money spent (or received, when negative) on a day.
type Expense struct {
	ID       string `json:"id"`
	Date     string `json:"date"`
	Category string `json:"category"` // fuel, service, tires, purchase, income or a cost category
	Title    string `json:"title"`
	Amount   int64  `json:"amount"`
}

// Expenses lists all money up to a day, repeating costs once per payment.
func (d *Data) Expenses(until string, fuel []FuelSeries) []Expense {
	until = d.lastDay(until)
	out := []Expense{}
	add := func(id, date, category, title string, amount int64) {
		if amount != 0 && day(date) <= until {
			out = append(out, Expense{id, day(date), category, title, amount})
		}
	}
	for _, s := range fuel {
		for _, p := range s.Points {
			add(p.ID, p.Date, "fuel", s.Category, p.Total)
		}
	}
	for _, s := range d.Services {
		add(s.ID, s.V.Date, "service", s.V.Title, s.V.Amount)
	}
	for _, t := range d.Tires {
		add(t.ID, t.V.BoughtDate, "tires", strings.TrimSpace(t.V.Manufacturer+" "+t.V.Model), t.V.Price)
	}
	for _, c := range d.Costs {
		category := c.V.Category
		if c.V.Amount < 0 {
			category = "income"
		}
		for _, p := range c.V.payments(until) {
			add(c.ID, p.Date, category, c.V.Title, p.Amount)
		}
	}
	if d.Car.PurchasePrice > 0 {
		date := cmp.Or(d.Car.PurchaseDate, d.firstDay(until))
		if n := d.Car.AmortizationMonths; n > 0 {
			for i := range n {
				add("", addMonths(date, i), "purchase", d.Car.Name, share(d.Car.PurchasePrice, n, i))
			}
		} else {
			add("", date, "purchase", d.Car.Name, d.Car.PurchasePrice)
		}
	}
	if d.Car.SoldDate != "" {
		add("", d.Car.SoldDate, "income", d.Car.Name, -d.Car.SalePrice)
	}
	slices.SortStableFunc(out, func(a, b Expense) int { return cmp.Compare(a.Date, b.Date) })
	return out
}

// share is part i of n of an amount, without losing a cent to rounding.
func share(amount int64, n, i int) int64 {
	return amount*int64(i+1)/int64(n) - amount*int64(i)/int64(n)
}

type payment struct {
	Date   string
	Amount int64
}

const maxPayments = 20_000

// payments are the dates a cost falls due on up to a day, spread over months when Split.
func (c Cost) payments(until string) []payment {
	if c.EndDate != "" {
		until = min(until, c.EndDate)
	}
	every := max(c.Every, 1)
	months := map[string]int{"month": 1, "quarter": 3, "year": 12}[c.Recurrence] * every
	var out []payment
	for i := 0; i < maxPayments; i++ {
		date := day(c.Date)
		switch {
		case c.Recurrence == "day":
			date = addDays(c.Date, i*every)
		case months > 0:
			date = addMonths(c.Date, i*months)
		case i > 0:
			return out
		}
		if date > until {
			return out
		}
		if c.Split && months > 1 {
			for k := range months {
				if m := addMonths(c.Date, i*months+k); m <= until {
					out = append(out, payment{m, share(c.Amount, months, k)})
				}
			}
			continue
		}
		out = append(out, payment{date, c.Amount})
	}
	return out
}

// Month is one month's distance and money.
type Month struct {
	Month    string           `json:"month"` // YYYY-MM
	Distance int64            `json:"distance"`
	Costs    map[string]int64 `json:"costs"` // by category, income negative
	Total    int64            `json:"total"` // without income
}

func (d *Data) months(today string, expenses []Expense) []Month {
	out := []Month{}
	index := map[string]int{}
	last := month(d.lastDay(today))
	points := rising(d.Points())
	for m := month(d.firstDay(today)); m <= last; m = month(addMonths(m+"-01", 1)) {
		next := addMonths(m+"-01", 1)
		index[m] = len(out)
		out = append(out, Month{Month: m, Costs: map[string]int64{},
			Distance: roundInt(odometerAt(points, next)) - roundInt(odometerAt(points, m+"-01"))})
	}
	for _, e := range expenses {
		if i, ok := index[month(e.Date)]; ok {
			out[i].Costs[e.Category] += e.Amount
			if e.Category != "income" {
				out[i].Total += e.Amount
			}
		}
	}
	return out
}

// Totals are the costs of a period. Net has income subtracted.
type Totals struct {
	From        string           `json:"from"`
	To          string           `json:"to"`
	Distance    int64            `json:"distance"`
	Costs       map[string]int64 `json:"costs"`
	Gross       int64            `json:"gross"`
	Income      int64            `json:"income"`
	Net         int64            `json:"net"`
	Running     int64            `json:"running"` // gross without the purchase
	PerDistance float64          `json:"per_distance"`
	PerMonth    int64            `json:"per_month"`
	PerDay      int64            `json:"per_day"`
}

const daysPerMonth = 30.4375

func (d *Data) totals(from, to string, expenses []Expense) Totals {
	t := Totals{From: from, To: to, Costs: map[string]int64{}}
	points := rising(d.Points())
	t.Distance = roundInt(odometerAt(points, to)) - roundInt(odometerAt(points, from))
	for _, e := range expenses {
		if e.Date < from || e.Date > to {
			continue
		}
		t.Costs[e.Category] += e.Amount
		if e.Category == "income" {
			t.Income -= e.Amount
		} else {
			t.Gross += e.Amount
		}
	}
	t.Net = t.Gross - t.Income
	t.Running = t.Gross - t.Costs["purchase"]
	days := float64(max(1, daysBetween(from, to)+1))
	if t.Distance > 0 {
		t.PerDistance = round2(float64(t.Running) / float64(t.Distance)) // minor units
	}
	t.PerMonth = roundInt(float64(t.Running) / days * daysPerMonth)
	t.PerDay = roundInt(float64(t.Running) / days)
	return t
}

// ---------- deadlines ----------

// Deadline is a reminder with what is left until it is due.
type Deadline struct {
	ID           string `json:"id"`
	Title        string `json:"title"`
	Type         string `json:"type"`
	DueDate      string `json:"due_date,omitempty"`
	DueOdometer  *int64 `json:"due_odometer,omitempty"`
	DaysLeft     *int   `json:"days_left,omitempty"`
	DistanceLeft *int64 `json:"distance_left,omitempty"`
	Expected     string `json:"expected,omitempty"` // when it is due at the usual distance per day
	State        string `json:"state"`              // overdue, soon, later, snoozed
	Repeats      bool   `json:"repeats"`
	Dismissed    bool   `json:"dismissed,omitempty"`
}

const (
	soonDays     = 30
	soonDistance = 1000
)

func (d *Data) deadlines(today string) []Deadline {
	out := []Deadline{}
	odometer, perDay := d.Odometer(), d.DistancePerDay(today)
	for _, r := range d.Reminders {
		v := r.V
		if v.DoneDate != "" {
			continue
		}
		l := Deadline{ID: r.ID, Title: v.Title, Type: cmp.Or(v.Type, "other"), Dismissed: v.Dismissed, State: "later",
			Repeats: v.AfterCount > 0 || v.AfterDistance > 0}
		switch {
		case v.DueDate != "":
			l.DueDate = v.DueDate
		case v.AfterUnit == "day":
			l.DueDate = addDays(v.StartDate, v.AfterCount)
		case v.AfterUnit == "month":
			l.DueDate = addMonths(v.StartDate, v.AfterCount)
		case v.AfterUnit == "year":
			l.DueDate = addMonths(v.StartDate, 12*v.AfterCount)
		}
		if l.DueDate != "" {
			n := daysBetween(today, l.DueDate)
			l.DaysLeft, l.Expected = &n, l.DueDate
			if n <= soonDays {
				l.State = "soon"
			}
		}
		if v.AfterDistance > 0 {
			due := v.StartOdometer + v.AfterDistance
			left := due - odometer
			l.DueOdometer, l.DistanceLeft = &due, &left
			if left <= soonDistance {
				l.State = "soon"
			}
			if left <= 0 {
				l.Expected = min(cmp.Or(l.Expected, today), today)
			} else if perDay > 0 {
				if n := math.Ceil(float64(left) / perDay); n < 36_500 {
					e := addDays(today, int(n))
					l.Expected = min(cmp.Or(l.Expected, e), e)
				}
			}
		}
		if l.DaysLeft != nil && *l.DaysLeft <= 0 || l.DistanceLeft != nil && *l.DistanceLeft <= 0 {
			l.State = "overdue"
		}
		if v.SnoozedUntil > today {
			l.State = "snoozed"
		}
		out = append(out, l)
	}
	slices.SortStableFunc(out, func(a, b Deadline) int {
		return cmp.Or(cmp.Compare(cmp.Or(a.Expected, "9999"), cmp.Or(b.Expected, "9999")), cmp.Compare(a.Title, b.Title))
	})
	return out
}

// Done is the reminder after it was dealt with on a day: a repeating one starts over, a
// one-off one is over.
func (r Reminder) Done(date string, odometer int64) Reminder {
	r.SnoozedUntil, r.Dismissed = "", false
	if r.AfterCount == 0 && r.AfterDistance == 0 {
		r.DoneDate = date
		return r
	}
	r.StartDate, r.StartOdometer = date, odometer
	r.DueDate = "" // from now on the time span counts
	return r
}

// ---------- trips ----------

// TripSum adds up trips that have ended.
type TripSum struct {
	Key      string `json:"key"`
	Count    int    `json:"count"`
	Distance int64  `json:"distance"`
}

// TripReport sums up the trip journal.
type TripReport struct {
	Count     int       `json:"count"`
	Open      int       `json:"open"`
	Distance  int64     `json:"distance"`
	Business  int64     `json:"business"`
	Private   int64     `json:"private"`
	Commute   int64     `json:"commute"`
	Costs     int64     `json:"costs"`
	ByPurpose []TripSum `json:"by_purpose"`
	ByMonth   []TripSum `json:"by_month"`
}

func (d *Data) trips() TripReport {
	r := TripReport{ByPurpose: []TripSum{}, ByMonth: []TripSum{}}
	sum := func(list *[]TripSum, key string, distance int64) {
		i := slices.IndexFunc(*list, func(s TripSum) bool { return s.Key == key })
		if i < 0 {
			*list = append(*list, TripSum{Key: key})
			i = len(*list) - 1
		}
		(*list)[i].Count++
		(*list)[i].Distance += distance
	}
	for _, t := range d.Trips {
		if t.V.OdometerEnd == nil {
			r.Open++
			continue
		}
		n := *t.V.OdometerEnd - t.V.OdometerStart
		r.Count++
		r.Distance += n
		r.Business += t.V.Business
		r.Private += t.V.Private
		r.Commute += t.V.Commute
		r.Costs += t.V.FuelCost + t.V.OtherCost
		sum(&r.ByPurpose, t.V.Purpose, n)
		sum(&r.ByMonth, month(t.V.Date), n)
	}
	slices.SortFunc(r.ByPurpose, func(a, b TripSum) int {
		return cmp.Or(cmp.Compare(b.Distance, a.Distance), cmp.Compare(a.Key, b.Key))
	})
	return r
}

// ---------- tyres ----------

// TireUse is how far a set has been driven.
type TireUse struct {
	ID       string `json:"id"`
	Name     string `json:"name"`
	Season   string `json:"season"`
	State    string `json:"state"` // mounted, stored, trashed
	Distance int64  `json:"distance"`
	Days     int    `json:"days"`
}

func (d *Data) tires(today string) []TireUse {
	out := []TireUse{}
	for _, t := range d.Tires {
		u := TireUse{ID: t.ID, Name: strings.TrimSpace(t.V.Manufacturer + " " + t.V.Model), Season: t.V.Season, State: "stored"}
		for _, m := range t.V.Mounts {
			to, date := d.Odometer(), d.lastDay(today)
			if m.OffOdometer != nil {
				to, date = *m.OffOdometer, m.OffDate
			} else {
				u.State = "mounted"
			}
			u.Distance += max(0, to-m.Odometer)
			u.Days += max(0, daysBetween(m.Date, date))
		}
		if t.V.TrashedDate != "" {
			u.State = "trashed"
		}
		out = append(out, u)
	}
	return out
}

// ---------- insights ----------

// Insights are conclusions from the records.
type Insights struct {
	Unusual  []Unusual `json:"unusual"`  // consumption far from the usual
	Forecast Forecast  `json:"forecast"` // the next 12 months
	Value    *Value    `json:"value"`    // nil without a purchase price and date
}

// Unusual is a refueling whose consumption differs from the ones before it.
type Unusual struct {
	RefuelingID string  `json:"refueling_id"`
	Date        string  `json:"date"`
	Consumption float64 `json:"consumption"`
	Usual       float64 `json:"usual"`
	Percent     int     `json:"percent"`
}

// Forecast is the expected cost of the next 12 months.
type Forecast struct {
	Distance  int64 `json:"distance"`
	Fuel      int64 `json:"fuel"`
	Recurring int64 `json:"recurring"` // known payments
	Service   int64 `json:"service"`   // at the pace of the last two years, with tyres
	Total     int64 `json:"total"`
}

// Value is what the car lost since it was bought.
type Value struct {
	Paid         int64   `json:"paid"`
	Now          int64   `json:"now"`
	Estimated    bool    `json:"estimated"`     // from a usual yearly loss, not an entered value
	PerDistance  float64 `json:"per_distance"`  // loss, minor units
	TrueDistance float64 `json:"true_distance"` // all costs with the loss, minor units
}

const (
	unusualPercent = 15
	yearlyLoss     = 0.15
)

func (d *Data) insights(today string, r *Report) Insights {
	in := Insights{Unusual: []Unusual{}}
	yearAgo := addMonths(today, -12)
	for _, s := range r.Consumption {
		var before []float64
		for _, p := range s.Points {
			if p.Consumption == nil {
				continue
			}
			if n := len(before); n >= 5 {
				last := slices.Sorted(slices.Values(before[max(0, n-10):]))
				usual := last[len(last)/2]
				if len(last)%2 == 0 {
					usual = (last[len(last)/2-1] + usual) / 2
				}
				pct := int(math.Round((*p.Consumption/usual - 1) * 100))
				if (pct >= unusualPercent || pct <= -unusualPercent) && day(p.Date) >= yearAgo {
					in.Unusual = append(in.Unusual, Unusual{p.ID, day(p.Date), *p.Consumption, round2(usual), pct})
				}
			}
			before = append(before, *p.Consumption)
		}
	}
	if d.Car.SoldDate == "" {
		in.Forecast = d.forecast(today, r)
	}
	in.Value = d.value(today, r)
	return in
}

func (d *Data) forecast(today string, r *Report) Forecast {
	f := Forecast{Distance: roundInt(d.DistancePerDay(today) * 365)}
	yearAgo := addMonths(today, -12)
	// fuel: cost per distance of the last year, for every category together
	var spent int64
	first := today
	for _, s := range r.Consumption {
		for i, p := range s.Points {
			if day(p.Date) < yearAgo {
				continue
			}
			if i > 0 { // the first fill-up paid for no distance yet
				spent += p.Total
				first = min(first, day(s.Points[i-1].Date))
			}
		}
	}
	points := rising(d.Points())
	if driven := float64(d.Odometer()) - odometerAt(points, first); driven > 0 {
		f.Fuel = roundInt(float64(spent) / driven * float64(f.Distance))
	}
	next := addMonths(today, 12)
	for _, c := range d.Costs {
		if c.V.Recurrence == "" || c.V.Amount < 0 {
			continue
		}
		for _, p := range c.V.payments(next) {
			if p.Date > today {
				f.Recurring += p.Amount
			}
		}
	}
	from := max(d.firstDay(today), addMonths(today, -24))
	var service int64
	for _, s := range d.Services {
		if day(s.V.Date) >= from && day(s.V.Date) <= today {
			service += s.V.Amount
		}
	}
	for _, t := range d.Tires {
		if t.V.BoughtDate >= from && t.V.BoughtDate <= today {
			service += t.V.Price
		}
	}
	f.Service = roundInt(float64(service) * 365 / float64(max(365, daysBetween(from, today))))
	f.Total = f.Fuel + f.Recurring + f.Service
	return f
}

func (d *Data) value(today string, r *Report) *Value {
	c := d.Car
	if c.PurchasePrice == 0 || c.PurchaseDate == "" || c.PurchaseDate > today {
		return nil
	}
	v := &Value{Paid: c.PurchasePrice}
	lose := func(value int64, since string) int64 {
		return roundInt(float64(value) * math.Pow(1-yearlyLoss, float64(max(0, daysBetween(since, today)))/365.25))
	}
	switch {
	case c.SoldDate != "" && c.SalePrice > 0:
		v.Now = c.SalePrice
	case c.CurrentValue > 0:
		since := cmp.Or(c.CurrentValueDate, today)
		v.Now, v.Estimated = lose(c.CurrentValue, since), daysBetween(since, today) > 90
	default:
		v.Now, v.Estimated = lose(c.PurchasePrice, c.PurchaseDate), true
	}
	if driven := r.Odometer - c.InitialOdometer; driven > 0 {
		loss := float64(v.Paid - v.Now)
		v.PerDistance = round2(loss / float64(driven))
		v.TrueDistance = round2((loss + float64(r.Totals.Running)) / float64(driven))
	}
	return v
}

// ---------- problems ----------

// OdometerProblem is a reading lower than an earlier one.
type OdometerProblem struct {
	Date     string `json:"date"`
	Odometer int64  `json:"odometer"`
	Earlier  int64  `json:"earlier"`
}

func (d *Data) problems() []OdometerProblem {
	out := []OdometerProblem{}
	var top int64
	for _, p := range d.Points() {
		if x := (OdometerProblem{p.Date, p.Odometer, top}); p.Odometer < top && (len(out) == 0 || out[len(out)-1] != x) {
			out = append(out, x)
		}
		top = max(top, p.Odometer)
	}
	return out
}
