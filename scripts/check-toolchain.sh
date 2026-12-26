#!/usr/bin/env bash
# Versions are pinned in mise.toml; fails when a file that repeats one differs.
set -euo pipefail
cd "$(dirname "$0")/.."
pinned() { sed -nE "s/^$1 = \"([^\"]+)\".*/\1/p" mise.toml; }
fail=0
check() { # NAME VERSION FILE PATTERN
  if grep -qF -- "$4" "$3"; then echo "ok: $1 $2 in $3"; else echo "::error::$3 does not use $1 $2 from mise.toml"; fail=1; fi
}
go=$(pinned go) node=$(pinned node) pnpm=$(pinned pnpm)
check go "$go" go.mod "go $go"
check go "$go" Containerfile "golang:$go-"
check node "$node" Containerfile "node:$node-"
check pnpm "$pnpm" Containerfile "pnpm@$pnpm"
check pnpm "$pnpm" web/package.json "pnpm@$pnpm"
exit $fail
