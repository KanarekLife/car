// Package migrations embeds the database schema (docs/migrations.md).
package migrations

import "embed"

// FS holds the migrations, applied in name order.
//
//go:embed *.sql
var FS embed.FS
