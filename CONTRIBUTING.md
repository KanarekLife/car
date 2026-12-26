# Contributing

`mise install` installs the tools. `make db`, `make dev-server` and `make dev-web` run the app at
<http://localhost:5173>, without sign-in. `make check` runs what CI does for the server and the web app,
`make android-test` for Android. The Go tests start a throwaway PostgreSQL with podman.

- Features go into the web app **and** the Android app.
- Reports exist in Go and Kotlin ([ADR 0002](docs/adr/0002-reports-in-go-and-kotlin.md)). Change both, then
  update the expected results with `go test ./internal/car -run TestReports -update` and read the diff.
- Colours come from `design/tokens.json`; `make tokens` generates the CSS and the Kotlin.
- Schema changes only add ([docs/migrations.md](docs/migrations.md)).
- Test data is made up. No real cars, plates, VINs, names or places.

## Commits

[Conventional Commits](https://www.conventionalcommits.org/): `type(scope): subject`, lower case, imperative.
Types: feat, fix, perf, refactor, docs, test, build, ci, chore, revert. Scopes (optional): api, web, android, mcp, store,
import, docs, deps, ci. `make hooks` checks this locally.
