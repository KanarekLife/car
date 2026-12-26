// Package pgtest gives tests a fresh, empty PostgreSQL database.
//
// The server is TEST_DATABASE_URL when set (any database on it works: the
// helper connects to it to create per-test databases, so the role needs
// CREATEDB). Otherwise a throwaway podman container
// (docker.io/library/postgres:18, override with PGTEST_IMAGE) is started once
// and shared by every test process of the `go test` run; it removes itself after
// 30 minutes. Without either, tests skip.
package pgtest

import (
	"context"
	"crypto/rand"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/stdlib"
)

// Container is the name of the shared test container.
const Container = "car-pgtest"

var (
	once    sync.Once
	baseURL string
	initErr error
)

// URL returns the connection string of a new empty database, dropped when the test ends.
func URL(t testing.TB) string {
	t.Helper()
	once.Do(func() { baseURL, initErr = server() })
	if errors.Is(initErr, errNoPodman) {
		t.Skip("pgtest: no PostgreSQL for tests; set TEST_DATABASE_URL or install podman")
	}
	if initErr != nil {
		t.Fatalf("pgtest: %v", initErr)
	}
	name := "t_" + randomHex(8)
	admin, err := sql.Open("pgx", baseURL)
	if err != nil {
		t.Fatal(err)
	}
	defer admin.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	if _, err := admin.ExecContext(ctx, `CREATE DATABASE `+name); err != nil {
		t.Fatalf("pgtest: create database: %v", err)
	}
	t.Cleanup(func() {
		db, err := sql.Open("pgx", baseURL)
		if err != nil {
			return
		}
		defer db.Close()
		ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
		defer cancel()
		db.ExecContext(ctx, `DROP DATABASE IF EXISTS `+name+` WITH (FORCE)`)
	})
	return withDatabase(baseURL, name)
}

func withDatabase(raw, name string) string {
	u, err := url.Parse(raw)
	if err != nil {
		return raw
	}
	u.Path = "/" + name
	return u.String()
}

func randomHex(n int) string {
	b := make([]byte, n)
	rand.Read(b)
	return hex.EncodeToString(b)
}

var errNoPodman = errors.New("podman not found")

func server() (string, error) {
	_ = stdlib.GetDefaultDriver() // registers "pgx"
	if u := os.Getenv("TEST_DATABASE_URL"); u != "" {
		return u, ping(u, 10*time.Second)
	}
	if _, err := exec.LookPath("podman"); err != nil {
		return "", errNoPodman
	}
	// Serialize container start-up between the parallel test processes.
	lock, err := os.OpenFile(filepath.Join(os.TempDir(), Container+".lock"), os.O_CREATE|os.O_RDWR, 0o600)
	if err != nil {
		return "", err
	}
	defer lock.Close()
	if err := syscall.Flock(int(lock.Fd()), syscall.LOCK_EX); err != nil {
		return "", err
	}
	defer syscall.Flock(int(lock.Fd()), syscall.LOCK_UN)

	port, err := containerPort()
	if err != nil {
		image := os.Getenv("PGTEST_IMAGE")
		if image == "" {
			image = "docker.io/library/postgres:18"
		}
		exec.Command("podman", "rm", "-f", Container).Run()
		out, err := exec.Command("podman", "run", "-d", "--rm", "--name", Container, "--timeout", "1800",
			"-p", "127.0.0.1::5432", "-e", "POSTGRES_PASSWORD=test", "--tmpfs", "/var/lib/postgresql",
			image, "-c", "fsync=off", "-c", "synchronous_commit=off", "-c", "full_page_writes=off",
			"-c", "max_connections=500").CombinedOutput()
		if err != nil {
			return "", fmt.Errorf("podman run: %v: %s", err, strings.TrimSpace(string(out)))
		}
		if port, err = containerPort(); err != nil {
			return "", err
		}
	}
	u := "postgres://postgres:test@127.0.0.1:" + port + "/postgres?sslmode=disable"
	return u, ping(u, 60*time.Second)
}

func containerPort() (string, error) {
	out, err := exec.Command("podman", "port", Container, "5432/tcp").Output()
	if err != nil {
		return "", fmt.Errorf("container not running")
	}
	line := strings.TrimSpace(strings.SplitN(string(out), "\n", 2)[0])
	i := strings.LastIndex(line, ":")
	if i < 0 {
		return "", fmt.Errorf("unexpected podman port output %q", line)
	}
	return line[i+1:], nil
}

func ping(u string, wait time.Duration) error {
	db, err := sql.Open("pgx", u)
	if err != nil {
		return err
	}
	defer db.Close()
	deadline := time.Now().Add(wait)
	for {
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		err = db.PingContext(ctx)
		cancel()
		if err == nil {
			return nil
		}
		if time.Now().After(deadline) {
			return fmt.Errorf("postgres not reachable: %w", err)
		}
		time.Sleep(300 * time.Millisecond)
	}
}
