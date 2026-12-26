package store

import (
	"context"
	"encoding/json"
	"errors"
	"testing"
	"time"

	"github.com/KanarekLife/car/internal/car"
	"github.com/KanarekLife/car/internal/pgtest"
)

func open(t *testing.T) (*Store, string, string) {
	t.Helper()
	ctx := context.Background()
	s, err := Open(ctx, pgtest.URL(t))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(s.Close)
	a, err := s.UpsertUser(ctx, "a", "Ann")
	if err != nil {
		t.Fatal(err)
	}
	b, _ := s.UpsertUser(ctx, "b", "Ben")
	return s, a.ID, b.ID
}

func patch(s string) (m map[string]json.RawMessage) {
	if err := json.Unmarshal([]byte(s), &m); err != nil {
		panic(err)
	}
	return m
}

const newCar = `{"name":"V60","currency":"PLN","distance_unit":"km","volume_unit":"l","initial_odometer":100}`

func must[T any](t *testing.T) func(T, error) T {
	return func(v T, err error) T {
		t.Helper()
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
}

func TestPatchesMergeAndUndo(t *testing.T) {
	s, ann, ben := open(t)
	ctx := context.Background()
	ok := must[Record](t)
	ok(s.Apply(ctx, ann, SourceWeb, Mutation{ID: "1", CarID: "c", RecordID: "c", Kind: car.KindCar, Patch: patch(newCar)}))
	ok(s.Apply(ctx, ann, SourceWeb, Mutation{ID: "2", CarID: "c", RecordID: "x", Kind: car.KindCost, Patch: patch(`{"title":"Wash","date":"2026-01-01","amount":100,"category":"wash"}`)}))
	ok(s.Apply(ctx, ann, SourceAndroid, Mutation{ID: "3", CarID: "c", RecordID: "x", Kind: car.KindCost, Patch: patch(`{"amount":200}`)}))
	r := ok(s.Apply(ctx, ann, SourceAgent, Mutation{ID: "4", CarID: "c", RecordID: "x", Kind: car.KindCost, Patch: patch(`{"note":"hi"}`)}))
	if r.Seq != 4 {
		t.Fatalf("seq %d", r.Seq)
	}
	// the same mutation again changes nothing
	if again := ok(s.Apply(ctx, ann, SourceAndroid, Mutation{ID: "3", CarID: "c", RecordID: "x", Kind: car.KindCost, Patch: patch(`{"amount":200}`)})); again.Seq != 4 {
		t.Fatal("applied twice")
	}
	log := must[[]Change](t)(s.Changes(ctx, ann, "c", 0, 10))
	if len(log) != 4 || log[0].Source != SourceAgent || log[0].Label != "Wash" {
		t.Fatalf("%+v", log)
	}
	if _, err := s.Undo(ctx, ann, SourceAgent, "c", log[1].ID, SourceAgent); !errors.Is(err, ErrForbidden) {
		t.Fatal("an agent undid a person's change", err)
	}
	r = ok(s.Undo(ctx, ann, SourceWeb, "c", log[1].ID, ""))
	var c car.Cost
	json.Unmarshal(r.Data, &c)
	if c.Amount != 100 || c.Note != "hi" {
		t.Fatalf("%+v", c)
	}
	if _, err := s.Undo(ctx, ann, SourceWeb, "c", log[1].ID, ""); !errors.Is(err, ErrConflict) {
		t.Fatal("undone twice", err)
	}
	// delete, then undo the deletion
	ok(s.Apply(ctx, ann, SourceWeb, Mutation{ID: "5", CarID: "c", RecordID: "x", Kind: car.KindCost, Delete: true}))
	log = must[[]Change](t)(s.Changes(ctx, ann, "c", 0, 1))
	if r = ok(s.Undo(ctx, ann, SourceWeb, "c", log[0].ID, "")); r.Deleted {
		t.Fatal("still deleted")
	}
	// refused
	var bad InvalidError
	if _, err := s.Apply(ctx, ann, SourceWeb, Mutation{ID: "6", CarID: "c", RecordID: "x", Kind: car.KindCost, Patch: patch(`{"title":null}`)}); !errors.As(err, &bad) {
		t.Fatal(err)
	}
	if _, err := s.Apply(ctx, ann, SourceWeb, Mutation{ID: "7", CarID: "c", RecordID: "x", Kind: car.KindCost, Patch: patch(`{"attachments":[{"id":"nope","name":"a"}]}`)}); !errors.As(err, &bad) {
		t.Fatal(err)
	}
	for _, m := range []Mutation{{ID: "8", CarID: "c", RecordID: "c", Kind: car.KindCar, Patch: patch(newCar)}, {ID: "9", CarID: "c", RecordID: "y", Kind: car.KindOdometer, Patch: patch(`{"date":"2026-01-01","odometer":5}`)}} {
		if _, err := s.Apply(ctx, ben, SourceWeb, m); !errors.Is(err, ErrNotFound) {
			t.Fatal("a stranger got in", err)
		}
	}
}

func TestSharing(t *testing.T) {
	s, ann, ben := open(t)
	ctx := context.Background()
	must[Record](t)(s.Apply(ctx, ann, SourceWeb, Mutation{ID: "1", CarID: "c", RecordID: "c", Kind: car.KindCar, Patch: patch(newCar)}))
	if err := s.AddInvite(ctx, ann, "c", "h", "viewer", time.Now().Add(time.Hour)); err != nil {
		t.Fatal(err)
	}
	if i := must[Invite](t)(s.GetInvite(ctx, "h")); i.Car != "V60" || i.From != "Ann" {
		t.Fatalf("%+v", i)
	}
	must[string](t)(s.AcceptInvite(ctx, ben, "h"))
	if _, err := s.AcceptInvite(ctx, ben, "h"); !errors.Is(err, ErrNotFound) {
		t.Fatal("invite used twice")
	}
	edit := Mutation{ID: "2", CarID: "c", RecordID: "c", Kind: car.KindCar, Patch: patch(`{"name":"Mine"}`)}
	if _, err := s.Apply(ctx, ben, SourceWeb, edit); !errors.Is(err, ErrForbidden) {
		t.Fatal("a viewer edited", err)
	}
	if err := s.SetMember(ctx, ben, "c", ben, "owner"); !errors.Is(err, ErrForbidden) {
		t.Fatal("a viewer made themselves owner", err)
	}
	if err := s.SetMember(ctx, ann, "c", ben, "editor"); err != nil {
		t.Fatal(err)
	}
	must[Record](t)(s.Apply(ctx, ben, SourceWeb, edit))
	if _, err := s.Apply(ctx, ben, SourceWeb, Mutation{ID: "3", CarID: "c", RecordID: "c", Kind: car.KindCar, Delete: true}); !errors.Is(err, ErrForbidden) {
		t.Fatal("an editor deleted the car", err)
	}
	if err := s.SetMember(ctx, ann, "c", ann, ""); !errors.Is(err, ErrConflict) {
		t.Fatal("the last owner left", err)
	}
	must[Record](t)(s.Apply(ctx, ann, SourceWeb, Mutation{ID: "4", CarID: "c", RecordID: "c", Kind: car.KindCar, Delete: true}))
	if cars := must[[]CarInfo](t)(s.Cars(ctx, ann)); len(cars) != 0 {
		t.Fatal("still listed")
	}
	if err := s.RestoreCar(ctx, ben, "c"); !errors.Is(err, ErrNotFound) {
		t.Fatal(err)
	}
	if err := s.RestoreCar(ctx, ann, "c"); err != nil {
		t.Fatal(err)
	}
	if d, _, err := s.Load(ctx, ben, "c"); err != nil || d.Car.Name != "Mine" {
		t.Fatal(d, err)
	}
}
