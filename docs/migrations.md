# Migrations

`migrations/NNNN_name.sql` run in name order when the server starts, each in a transaction.

During a deploy the old version still runs on the new schema, so a migration only adds:
tables, indexes, and columns that are nullable or have a default. Remove or rename in a later
release, when no running version uses the old name. Never change a migration that was released.

Record data is JSON checked by `internal/car`, so a new field needs no migration. Give it to
the Go type, `web/src/fields.ts` and the app's `Fields.kt` and `Model.kt`; clients keep fields
that they don't know.
