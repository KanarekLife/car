// Command server runs Car.
package main

import (
	"bufio"
	"cmp"
	"context"
	"errors"
	"fmt"
	"io/fs"
	"log/slog"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"
	_ "time/tzdata"

	"github.com/KanarekLife/car/internal/api"
	"github.com/KanarekLife/car/internal/auth"
	"github.com/KanarekLife/car/internal/mcpserver"
	"github.com/KanarekLife/car/internal/store"
	"github.com/KanarekLife/car/internal/version"
	"github.com/KanarekLife/car/web"
)

func main() {
	if err := run(); err != nil {
		slog.Error("fatal", "err", err)
		os.Exit(1)
	}
}

func run() error {
	if err := loadDotEnv(".env"); err != nil {
		return err
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	addr := cmp.Or(os.Getenv("LISTEN_ADDR"), "127.0.0.1:8088")
	base := strings.TrimSuffix(cmp.Or(os.Getenv("PUBLIC_URL"), "http://localhost:8088"), "/")
	oidc, err := auth.OIDCFromEnv()
	if err != nil {
		return err
	}
	if oidc == nil {
		// Without sign-in everyone is the same user, so nobody else may reach the app.
		host, _, err := net.SplitHostPort(addr)
		u, uerr := url.Parse(base)
		if err != nil || uerr != nil || !auth.IsLoopback(host) || !auth.IsLoopback(u.Hostname()) {
			return errors.New("set OIDC_ISSUER, OIDC_CLIENT_ID and OIDC_GROUP: without sign-in the app only runs on localhost")
		}
		slog.Warn("no sign-in configured: everyone on this machine is the local user")
	}
	zone, err := time.LoadLocation(cmp.Or(os.Getenv("TIME_ZONE"), "Europe/Warsaw"))
	if err != nil {
		return fmt.Errorf("TIME_ZONE: %w", err)
	}
	db := os.Getenv("DATABASE_URL")
	if db == "" {
		return errors.New("DATABASE_URL is not set (`make db` starts a database for development)")
	}
	st, err := store.Open(ctx, db)
	if err != nil {
		return err
	}
	defer st.Close()

	static := web.Dist()
	if _, err := fs.Stat(static, "index.html"); err != nil {
		slog.Warn("the web app is not built: run `make web`")
	}
	s := &api.Server{Store: st, Auth: auth.New(st, base, oidc), MCP: mcpserver.Handler(st, zone), Static: static, Base: base, Zone: zone}
	hs := &http.Server{Addr: addr, Handler: s.Handler(), ReadHeaderTimeout: 10 * time.Second, IdleTimeout: 2 * time.Minute}
	failed := make(chan error, 1)
	go func() { failed <- hs.ListenAndServe() }()
	slog.Info("listening", "addr", addr, "version", version.Version)
	select {
	case err := <-failed:
		return err
	case <-ctx.Done():
	}
	stop()
	end, cancel := context.WithTimeout(context.Background(), 20*time.Second)
	defer cancel()
	return hs.Shutdown(end)
}

// loadDotEnv sets variables from a KEY=VALUE file; the real environment wins.
func loadDotEnv(path string) error {
	f, err := os.Open(path)
	if errors.Is(err, fs.ErrNotExist) {
		return nil
	}
	if err != nil {
		return err
	}
	defer f.Close()
	s := bufio.NewScanner(f)
	for s.Scan() {
		k, v, ok := strings.Cut(strings.TrimSpace(s.Text()), "=")
		if !ok || strings.HasPrefix(k, "#") {
			continue
		}
		if _, set := os.LookupEnv(k); !set {
			os.Setenv(k, strings.Trim(v, `"'`))
		}
	}
	return s.Err()
}
