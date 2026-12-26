#!/usr/bin/env bash
# Starts an image with an empty PostgreSQL and checks that it serves the app and asks for a
# sign-in: scripts/smoke.sh IMAGE [VERSION]. Removes all it started.
set -euo pipefail
image=$1 version=${2:-}
e=${CONTAINER_ENGINE:-podman}
id=car-smoke-$$
cleanup() { "$e" rm -f "$id" "$id-db" >/dev/null 2>&1 || true; "$e" network rm "$id" >/dev/null 2>&1 || true; }
trap cleanup EXIT
"$e" network create "$id" >/dev/null
"$e" run -d --name "$id-db" --network "$id" -e POSTGRES_USER=car -e POSTGRES_PASSWORD=car -e POSTGRES_DB=car docker.io/library/postgres:18 >/dev/null
for _ in $(seq 60); do "$e" exec "$id-db" pg_isready -h 127.0.0.1 -U car >/dev/null 2>&1 && break; sleep .5; done
"$e" run -d --name "$id" --network "$id" --read-only --tmpfs /tmp --cap-drop ALL -p 127.0.0.1::8080 \
  -e DATABASE_URL="postgres://car:car@$id-db:5432/car?sslmode=disable" -e PUBLIC_URL=https://car.example.com \
  -e OIDC_ISSUER=https://login.example.com/ -e OIDC_CLIENT_ID=car -e OIDC_GROUP=drivers "$image" >/dev/null
base=http://$("$e" port "$id" 8080/tcp | head -1)
for _ in $(seq 40); do curl -fsS -m 2 "$base/readyz" >/dev/null 2>&1 && break; sleep .5; done
expect() { # PATH STATUS
  got=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$base$1") || true
  [ "$got" = "$2" ] || { echo "$1 answered $got, not $2"; "$e" logs "$id"; exit 1; }
}
expect /readyz 200
expect / 200
expect /api/me 401
expect /mcp 401
expect /.well-known/oauth-protected-resource/mcp 200
grep -q '<div id="root">' <<< "$(curl -fsS "$base/")"
got=$(curl -s -o /dev/null -D - "$base/" | tr -d '\r' | sed -n 's/^[Xx]-[Aa]pp-[Vv]ersion: //p')
[ -z "$version" ] || [ "$got" = "$version" ] || { echo "version is $got, not $version"; exit 1; }
echo "OK: $image $got"
