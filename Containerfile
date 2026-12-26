FROM --platform=$BUILDPLATFORM docker.io/library/node:24.20.0-alpine AS web
WORKDIR /src/web
RUN npm install -g pnpm@12.29.0
COPY web/package.json web/pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY web/ ./
RUN pnpm build

FROM --platform=$BUILDPLATFORM docker.io/library/golang:1.27.5-alpine AS server
ARG TARGETOS=linux
ARG TARGETARCH
WORKDIR /src
COPY go.mod go.sum ./
RUN go mod download
COPY . .
COPY --from=web /src/web/dist ./web/dist
ARG VERSION=dev
RUN CGO_ENABLED=0 GOOS=${TARGETOS} GOARCH=${TARGETARCH} go build -trimpath -ldflags="-s -w -X github.com/KanarekLife/car/internal/version.Version=${VERSION}" -o /car ./cmd/server

# All data is in PostgreSQL. Uploads and imports pass through /tmp.
FROM gcr.io/distroless/static-debian13:nonroot
COPY --from=server /car /car
LABEL org.opencontainers.image.source="https://github.com/KanarekLife/car" \
      org.opencontainers.image.title="Car"
WORKDIR /
USER 10001:10001
ENV LISTEN_ADDR=:8080
EXPOSE 8080
ENTRYPOINT ["/car"]
