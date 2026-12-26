# API

JSON over HTTPS. Errors are `{"error": "text for the user"}`. Browsers use a session cookie, phones
`Authorization: Bearer car_…`, agents an access token of the identity provider at `/mcp`.

## Sync

`POST /api/sync` exchanges all records ([ADR 0001](adr/0001-records-and-patches.md)).

```json
{
  "cursors": {"<car id>": 41},
  "mutations": [
    {"id": "<uuid>", "car_id": "…", "record_id": "…", "kind": "refueling", "patch": {"total": 28224, "note": null}},
    {"id": "<uuid>", "car_id": "…", "record_id": "…", "kind": "cost", "delete": true}
  ]
}
```

```json
{
  "results": [{"id": "<mutation id>"}, {"id": "…", "error": "why it was refused"}],
  "cars": [{"id": "…", "role": "owner", "counter": 43, "records": [{"id": "…", "kind": "…", "data": {}, "deleted": false}]}]
}
```

- `cursors` has the counter last seen of every car the client keeps. Cars left out are sent whole.
- A result with `error` is final; don't send it again. When the request itself fails, send all of it again:
  a mutation is applied once.
- Forget cars that are missing from the answer. With `"reset": true`, forget the car's records first.
- The kinds are `car`, `refueling`, `cost`, `service`, `tires`, `reminder`, `trip` and `odometer`; their fields are in
  `internal/car/types.go`. Money is in minor units (×100), volume in thousandths, dates are `YYYY-MM-DD`.
- `attachments` are `{"id", "name"}`. Upload a file with `PUT /api/cars/{car}/files/{id}?name=` before the record that names it.

## Other endpoints

| Endpoint | What |
|---|---|
| `GET /api/me`, `PUT /api/me/prefs` | The user and their settings |
| `GET /api/devices`, `DELETE /api/devices/{id}` | Signed-in phones |
| `GET /api/cars/{car}/report?today=&guess=1` | All calculations |
| `GET /api/cars/{car}/history.pdf?today=&costs=1&fuel=1` | Report for a buyer |
| `GET /api/cars/{car}/changes?before=`, `POST …/changes/{id}/undo` | Change log, 50 at a time |
| `GET /api/cars/{car}/members`, `PUT`/`DELETE …/members/{user}` | Sharing |
| `POST /api/cars/{car}/invites`, `GET`/`POST /api/invites/{code}` | Invitation links |
| `GET /api/cars/deleted`, `POST /api/cars/{car}/restore` | Deleted cars |
| `POST /api/import?currency=&zone=&car=&apply=1` | Import; only a preview without `apply` |
| `GET /api/backup.zip` | Everything, with attachments and CSV files |

## Signing in a phone

1. Open `/app-login?state=…&code_challenge=…&device_name=…` in the browser (S256 challenge).
2. After the user agrees it opens `carapp://auth?code=…&state=…`, or `…?error=access_denied`.
3. `POST /api/app-tokens` with `{"code", "code_verifier", "app_version"}` answers `{"token": "car_…"}`.

## MCP

`/mcp` speaks streamable HTTP. Clients find the sign-in through
`/.well-known/oauth-protected-resource/mcp` and register at `/oauth/register`. Agents can read
everything, add records, change them and undo changes. They can't delete anything.
