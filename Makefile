.PHONY: build web server test check tokens db db-stop dev-server dev-web container android android-test hooks

VERSION ?= $(shell (git describe --tags --always --dirty --match 'v[0-9]*' 2>/dev/null || echo dev) | sed 's/^v//')
DB_PORT ?= 5434
DB_IMAGE ?= docker.io/library/postgres:18
DEV_DATABASE_URL ?= postgres://car:car@127.0.0.1:$(DB_PORT)/car?sslmode=disable

build: web server

web:
	cd web && pnpm install --frozen-lockfile && pnpm build

server:
	CGO_ENABLED=0 go build -trimpath -ldflags="-s -w -X github.com/KanarekLife/car/internal/version.Version=$(VERSION)" -o bin/car ./cmd/server

# The Go tests need TEST_DATABASE_URL, or podman for a throwaway PostgreSQL.
test:
	go vet ./...
	go test ./...
	cd web && pnpm typecheck && pnpm test

# What CI checks, without Android and the container.
check: test
	@out=$$(gofmt -l cmd internal migrations web/embed.go); [ -z "$$out" ] || { echo "gofmt needed: $$out"; exit 1; }
	node scripts/gen-tokens.mjs --check
	go mod tidy -diff

# design/tokens.json to web/src/tokens.css and the Android app's Tokens.kt.
tokens:
	node scripts/gen-tokens.mjs

# A database for development, kept in the volume car-db.
db:
	@podman start car-db >/dev/null 2>&1 || podman run -d --name car-db -p 127.0.0.1:$(DB_PORT):5432 \
		-e POSTGRES_USER=car -e POSTGRES_PASSWORD=car -e POSTGRES_DB=car -v car-db:/var/lib/postgresql $(DB_IMAGE) >/dev/null
	@until podman exec car-db pg_isready -h 127.0.0.1 -U car -d car >/dev/null 2>&1; do sleep 0.5; done

db-stop:
	-podman stop car-db

# Development: run both and open http://localhost:5173.
dev-server: db
	DATABASE_URL="$${DATABASE_URL:-$(DEV_DATABASE_URL)}" go run ./cmd/server

dev-web:
	cd web && pnpm install --frozen-lockfile && pnpm dev

container:
	podman build --build-arg VERSION=$(VERSION) -t car:$(VERSION) -f Containerfile .

android:
	cd android && ./gradlew assembleDebug

android-test:
	cd android && ./gradlew testDebugUnitTest lintDebug

hooks:
	npx --yes lefthook@2.3.3 install
