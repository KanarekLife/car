package car

import (
	"encoding/json"
	"fmt"
	"math"
	"slices"
)

// MoneyFields hold minor units and VolumeFields thousandths, in every kind of record.
var (
	MoneyFields  = []string{"total", "amount", "price", "purchase_price", "current_value", "sale_price", "fuel_cost", "other_cost"}
	VolumeFields = []string{"volume", "fuel_volume", "capacity"}
)

func scale(field string) float64 {
	switch {
	case slices.Contains(MoneyFields, field):
		return 100
	case slices.Contains(VolumeFields, field):
		return 1000
	}
	return 0
}

// Human turns the fields of a record into plain units: 267.95 instead of 26795.
func Human(data json.RawMessage) (map[string]any, error) {
	var v map[string]any
	err := json.Unmarshal(data, &v)
	convert(v, func(f, by float64) float64 { return f / by })
	return v, err
}

// FromHuman is the opposite, as a patch.
func FromHuman(v map[string]any) (map[string]json.RawMessage, error) {
	convert(v, func(f, by float64) float64 { return math.Round(f * by) })
	out := map[string]json.RawMessage{}
	for k, x := range v {
		raw, err := json.Marshal(x)
		if err != nil {
			return nil, fmt.Errorf("%s: %w", k, err)
		}
		out[k] = raw
	}
	return out, nil
}

func convert(v map[string]any, f func(n, by float64) float64) {
	for k, x := range v {
		switch x := x.(type) {
		case float64:
			if by := scale(k); by > 0 {
				v[k] = f(x, by)
			}
		case []any:
			for _, e := range x {
				if m, ok := e.(map[string]any); ok {
					convert(m, f)
				}
			}
		}
	}
}

// Diff is the patch that turns one record's data into another's.
func Diff(from, to any) (map[string]json.RawMessage, error) {
	var maps [2]map[string]json.RawMessage
	for i, v := range []any{from, to} {
		raw, err := json.Marshal(v)
		if err != nil {
			return nil, err
		}
		if err := json.Unmarshal(raw, &maps[i]); err != nil {
			return nil, err
		}
	}
	out := map[string]json.RawMessage{}
	for k, v := range maps[1] {
		if string(maps[0][k]) != string(v) {
			out[k] = v
		}
	}
	for k := range maps[0] {
		if _, ok := maps[1][k]; !ok {
			out[k] = json.RawMessage("null")
		}
	}
	return out, nil
}
