# 0001. Records, patches and per-car sync

- Status: Accepted
- Date: 2026-12-26

## Context
The Android app works fully offline, several people can share a car, and every change must
be visible and undoable, including those made by agents over MCP.

## Decision
- Everything about a car is a **record**: `id`, `car_id`, `kind`, JSON `data`. Go types in
  `internal/car` validate the data. The car itself is a record whose id is the car's id.
- A change is a **patch**: only the fields that changed, `null` removes one. The server
  applies it to the current data, so edits of different fields merge. For the same field the
  last one to arrive wins and the earlier value stays in the change log. Lists (parts,
  tyre mounts, tanks) are one field.
- Editing a deleted record brings it back: losing an edit is worse than an extra entry.
- Clients make record ids and mutation ids. A mutation applied twice changes nothing.
- Each car has a counter, raised under a row lock. A client asks for everything after the
  counter it last saw, so no change can be skipped.
- Undo restores the fields a change touched, only where they still have the value it wrote.
- Stations and fuel types are plain fields of a refueling; the lists are derived.
- Money is in minor units, volume in thousandths (ml, Wh), odometer in whole units.

## Consequences
Reports are computed in code, not SQL; a car has a few thousand records at most.
