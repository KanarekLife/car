// Package auth signs people in with OpenID Connect. Browsers get a session cookie, phones a
// token of their own (swapped for a one-time code, with PKCE), and agents use the sign-in
// service's access tokens on /mcp only. No kind of credential works in place of another.
package auth

import (
	"cmp"
	"context"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"log/slog"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strings"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"golang.org/x/oauth2"

	"github.com/KanarekLife/car/internal/store"
)

const (
	sessionAge   = 30 * 24 * time.Hour
	loginAge     = 10 * time.Minute
	codeAge      = 2 * time.Minute
	appRedirect  = "carapp://auth"
	callbackPath = "/oauth/callback"
	// TokenPrefix lets people and secret scanners recognise a phone's token.
	TokenPrefix = "car_"
)

var mcpScopes = []string{"openid", "profile", "groups", "offline_access"}

// Auth handles sign-in. Without an issuer everyone is the local developer.
type Auth struct {
	store  *store.Store
	base   string // public address, without a slash at the end
	issuer *issuer
}

// New makes an Auth. oidc is nil for local development.
func New(s *store.Store, publicURL string, cfg *OIDCConfig) *Auth {
	a := &Auth{store: s, base: strings.TrimSuffix(publicURL, "/")}
	if cfg != nil {
		a.issuer = newIssuer(*cfg)
	}
	return a
}

// IsLoopback reports whether a host name is this machine.
func IsLoopback(host string) bool {
	ip := net.ParseIP(host)
	return host == "localhost" || ip != nil && ip.IsLoopback()
}

// Hash is how tokens and codes are stored. They have 256 bits, so a fast hash will do.
func Hash(s string) string {
	h := sha256.Sum256([]byte(s))
	return hex.EncodeToString(h[:])
}

// Secret is a new random token.
func Secret() string {
	b := make([]byte, 32)
	rand.Read(b)
	return base64.RawURLEncoding.EncodeToString(b)
}

// ---------- requests ----------

type identity struct {
	user   store.User
	device string // set for phones
}

type key struct{}

// User is the signed-in user of a request that went through Require.
func User(ctx context.Context) store.User { return ctx.Value(key{}).(identity).user }

// Device is the phone a request came from, "" for browsers and agents.
func Device(ctx context.Context) string { return ctx.Value(key{}).(identity).device }

func with(r *http.Request, id identity) *http.Request {
	return r.WithContext(context.WithValue(r.Context(), key{}, id))
}

func bearer(r *http.Request) string {
	scheme, token, _ := strings.Cut(r.Header.Get("Authorization"), " ")
	if !strings.EqualFold(scheme, "Bearer") {
		return ""
	}
	return strings.TrimSpace(token)
}

func (a *Auth) identify(r *http.Request) (identity, error) {
	if r.Header.Get("Authorization") != "" { // wins over a cookie, also when it is wrong
		u, d, err := a.store.DeviceUser(r.Context(), Hash(bearer(r)), label(r.Header.Get("X-Client-Version"), 32))
		return identity{u, d}, err
	}
	if a.issuer == nil {
		u, err := a.store.UpsertUser(r.Context(), "local", "Local user")
		return identity{user: u}, err
	}
	c, err := r.Cookie(a.cookie("session"))
	if err != nil {
		return identity{}, store.ErrNotFound
	}
	u, err := a.store.SessionUser(r.Context(), Hash(c.Value))
	return identity{user: u}, err
}

// Require lets signed-in requests through.
func (a *Auth) Require(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		id, err := a.identify(r)
		if errors.Is(err, store.ErrNotFound) {
			fail(w, http.StatusUnauthorized, "Sign in first")
			return
		}
		if err != nil {
			slog.Error("sign-in check failed", "err", err)
			fail(w, http.StatusInternalServerError, "Something went wrong")
			return
		}
		next.ServeHTTP(w, with(r, id))
	})
}

func send(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	json.NewEncoder(w).Encode(v)
}

func fail(w http.ResponseWriter, status int, text string) {
	send(w, status, map[string]string{"error": text})
}

// ---------- browsers ----------

// cookie names: the __Host- prefix keeps other subdomains from setting ours.
func (a *Auth) cookie(name string) string {
	if strings.HasPrefix(a.base, "https:") {
		return "__Host-car_" + name
	}
	return "car_" + name
}

func (a *Auth) setCookie(w http.ResponseWriter, name, value string, age time.Duration) {
	c := &http.Cookie{Name: a.cookie(name), Value: value, Path: "/", MaxAge: int(age.Seconds()), HttpOnly: true,
		SameSite: http.SameSiteLaxMode, Secure: strings.HasPrefix(a.base, "https:")}
	if value == "" {
		c.MaxAge = -1
	}
	http.SetCookie(w, c)
}

// login is a sign-in on its way. It stays in the browser that started it: only that browser
// has the state and nonce the answer must match.
type login struct{ State, Nonce, Verifier, Return string }

func (a *Auth) oauth(endpoint oauth2.Endpoint) *oauth2.Config {
	return &oauth2.Config{ClientID: a.issuer.cfg.ClientID, Endpoint: endpoint, RedirectURL: a.base + callbackPath,
		Scopes: []string{oidc.ScopeOpenID, "profile", "groups"}}
}

// Login sends the browser to the sign-in service.
func (a *Auth) Login(w http.ResponseWriter, r *http.Request) {
	back := localPath(r.URL.Query().Get("next"))
	if a.issuer == nil {
		http.Redirect(w, r, back, http.StatusFound)
		return
	}
	endpoint, _, err := a.issuer.discover()
	if err != nil {
		page(w, http.StatusServiceUnavailable, "Can't sign in", "The sign-in service can't be reached right now. Try again in a moment.")
		return
	}
	l := login{Secret(), Secret(), oauth2.GenerateVerifier(), back}
	raw, _ := json.Marshal(l)
	a.setCookie(w, "login", base64.RawURLEncoding.EncodeToString(raw), loginAge)
	w.Header().Set("Cache-Control", "no-store")
	http.Redirect(w, r, a.oauth(endpoint).AuthCodeURL(l.State, oidc.Nonce(l.Nonce), oauth2.S256ChallengeOption(l.Verifier)), http.StatusFound)
}

// Callback is where the sign-in service sends the browser back to.
func (a *Auth) Callback(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Cache-Control", "no-store")
	var l login
	if c, err := r.Cookie(a.cookie("login")); err == nil {
		raw, _ := base64.RawURLEncoding.DecodeString(c.Value)
		json.Unmarshal(raw, &l)
	}
	a.setCookie(w, "login", "", 0)
	q := r.URL.Query()
	if a.issuer == nil || l.State == "" || !same(l.State, q.Get("state")) {
		page(w, http.StatusBadRequest, "Sign-in expired", "This sign-in is too old, or was started in another browser or tab.")
		return
	}
	if e := q.Get("error"); e != "" {
		slog.Warn("sign-in refused", "error", e, "description", q.Get("error_description"))
		page(w, http.StatusForbidden, "Not signed in", "The sign-in service refused the sign-in.")
		return
	}
	t, err := a.exchange(r.Context(), l, q.Get("code"))
	switch {
	case errors.Is(err, errIssuerDown):
		page(w, http.StatusServiceUnavailable, "Can't sign in", "The sign-in service can't be reached right now. Try again in a moment.")
		return
	case errors.Is(err, errNoGroup):
		page(w, http.StatusForbidden, "No access", "Your account isn't allowed to use this app.")
		return
	case err != nil:
		slog.Warn("sign-in failed", "err", err)
		page(w, http.StatusForbidden, "Not signed in", "The sign-in couldn't be verified.")
		return
	}
	secret := Secret()
	u, err := a.store.UpsertUser(r.Context(), t.Subject, t.Name)
	if err == nil {
		err = a.store.AddSession(r.Context(), Hash(secret), u.ID, time.Now().Add(sessionAge))
	}
	if err != nil {
		slog.Error("sign-in failed", "err", err)
		page(w, http.StatusInternalServerError, "Can't sign in", "Something went wrong. Try again.")
		return
	}
	a.setCookie(w, "session", secret, sessionAge)
	http.Redirect(w, r, localPath(l.Return), http.StatusFound)
}

func (a *Auth) exchange(ctx context.Context, l login, code string) (token, error) {
	endpoint, _, err := a.issuer.discover()
	if err != nil {
		return token{}, err
	}
	res, err := a.oauth(endpoint).Exchange(oidc.ClientContext(ctx, a.issuer.client), code, oauth2.VerifierOption(l.Verifier))
	if err != nil {
		if refused, ok := errors.AsType[*oauth2.RetrieveError](err); ok && refused.Response.StatusCode < 500 {
			return token{}, fmt.Errorf("the issuer refused the code: %s", cmp.Or(refused.ErrorCode, refused.Response.Status))
		}
		return token{}, errIssuerDown
	}
	raw, _ := res.Extra("id_token").(string)
	t, err := a.issuer.verify(ctx, raw)
	if err != nil && !errors.Is(err, errNoGroup) {
		return token{}, err
	}
	if !same(t.Nonce, l.Nonce) {
		return token{}, errors.New("the ID token belongs to another sign-in")
	}
	return t, err
}

// Logout ends a browser's session.
func (a *Auth) Logout(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie(a.cookie("session")); err == nil {
		if err := a.store.DeleteSession(r.Context(), Hash(c.Value)); err != nil {
			fail(w, http.StatusInternalServerError, "Something went wrong")
			return
		}
	}
	a.setCookie(w, "session", "", 0)
	w.WriteHeader(http.StatusNoContent)
}

func same(a, b string) bool { return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1 }

var unsafePath = regexp.MustCompile(`[\\\x00-\x20\x7f]`)

// localPath is p when it is a path of this app, else "/".
func localPath(p string) string {
	u, err := url.Parse(p)
	if err != nil || u.Scheme != "" || u.Host != "" || len(p) > 1000 || !strings.HasPrefix(p, "/") || strings.HasPrefix(p, "//") || unsafePath.MatchString(p) {
		return "/"
	}
	return p
}

// label makes text from outside fit to store and show.
func label(s string, limit int) string {
	r := []rune(strings.Map(func(c rune) rune {
		if c < 0x20 || c >= 0x7f && c < 0xa0 || c >= 0x200b && c <= 0x202e || c >= 0x2060 && c <= 0x206f {
			return -1
		}
		return c
	}, s))
	return strings.TrimSpace(string(r[:min(len(r), limit)]))
}

const style = `body{font:18px/1.5 system-ui,sans-serif;background:#eef0ec;color:#17201c;max-width:30rem;margin:12vh auto;padding:0 1.25rem}h1{line-height:1.15}
a{color:#00603f}button{font:inherit;font-weight:700;padding:.7rem 1.2rem;border:0;border-radius:8px;margin-right:.6rem;cursor:pointer;background:#f2b600;color:#17201c}
button[value=cancel]{background:#dfe3de}@media(prefers-color-scheme:dark){body{background:#1b211f;color:#eef0ec}a{color:#6fcaa4}button[value=cancel]{background:#3c4341;color:#eef0ec}}`

func shell(w http.ResponseWriter, status int, title, body string) {
	h := w.Header()
	h.Set("Content-Type", "text/html; charset=utf-8")
	h.Set("Cache-Control", "no-store")
	h.Set("Referrer-Policy", "same-origin")
	w.WriteHeader(status)
	fmt.Fprintf(w, `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>%s</title><style>%s</style><h1>%[1]s</h1>%[3]s</html>`, html.EscapeString(title), style, body)
}

func page(w http.ResponseWriter, status int, title, text string) {
	shell(w, status, title, "<p>"+html.EscapeString(text)+`</p><p><a href="/">Try again</a></p>`)
}

// ---------- phones ----------

var challengeRE = regexp.MustCompile(`^[A-Za-z0-9_-]{43}$`)

// AppLogin asks whether to sign a phone in. A link alone must never do that, so it takes a
// click; the answer goes to the app's own address only.
func (a *Auth) AppLogin(w http.ResponseWriter, r *http.Request) {
	r.Body = http.MaxBytesReader(w, r.Body, 16<<10)
	if err := r.ParseForm(); err != nil {
		page(w, http.StatusBadRequest, "Can't sign in", "The request is broken.")
		return
	}
	challenge, state, device := r.Form.Get("code_challenge"), r.Form.Get("state"), cmp.Or(label(r.Form.Get("device_name"), 80), "Android phone")
	if !challengeRE.MatchString(challenge) || state == "" || len(state) > 128 {
		page(w, http.StatusBadRequest, "Can't sign in", "Start again in the app.")
		return
	}
	id, err := a.identify(r)
	if err != nil || id.device != "" {
		if r.Method != http.MethodGet {
			page(w, http.StatusUnauthorized, "Signed out", "Start again in the app.")
			return
		}
		http.Redirect(w, r, "/login?next="+url.QueryEscape(r.URL.RequestURI()), http.StatusFound)
		return
	}
	w.Header().Set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'self' carapp:")
	if r.Method == http.MethodGet {
		fields := ""
		for k, v := range map[string]string{"code_challenge": challenge, "state": state, "device_name": device} {
			fields += fmt.Sprintf(`<input type="hidden" name="%s" value="%s">`, k, html.EscapeString(v))
		}
		shell(w, http.StatusOK, "Sign in on "+device+"?", `<p>The app will see and change your cars as `+html.EscapeString(id.user.Name)+
			`. Only continue if you just started this on your phone.</p><form method="post" action="/app-login">`+fields+
			`<button name="decision" value="allow">Sign in</button><button name="decision" value="cancel">Cancel</button></form>`)
		return
	}
	q := url.Values{"state": {state}}
	if r.Form.Get("decision") == "allow" {
		code := Secret()
		if err := a.store.AddLoginCode(r.Context(), Hash(code), id.user.ID, challenge, device, time.Now().Add(codeAge)); err != nil {
			slog.Error("app sign-in failed", "err", err)
			page(w, http.StatusInternalServerError, "Can't sign in", "Something went wrong. Start again in the app.")
			return
		}
		q.Set("code", code)
	} else {
		q.Set("error", "access_denied")
	}
	http.Redirect(w, r, appRedirect+"?"+q.Encode(), http.StatusSeeOther)
}

// AppToken swaps a phone's one-time code for its token.
func (a *Auth) AppToken(w http.ResponseWriter, r *http.Request) {
	var in struct {
		Code     string `json:"code"`
		Verifier string `json:"code_verifier"`
		Version  string `json:"app_version"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16<<10)).Decode(&in); err != nil {
		fail(w, http.StatusBadRequest, "The request is broken")
		return
	}
	user, challenge, device, err := a.store.TakeLoginCode(r.Context(), Hash(in.Code))
	sum := sha256.Sum256([]byte(in.Verifier))
	if errors.Is(err, store.ErrNotFound) || err == nil && (len(in.Verifier) < 43 || !same(base64.RawURLEncoding.EncodeToString(sum[:]), challenge)) {
		fail(w, http.StatusBadRequest, "This sign-in has expired. Start again")
		return
	}
	token := TokenPrefix + Secret()
	if err == nil {
		_, err = a.store.AddDevice(r.Context(), user, device, Hash(token), label(in.Version, 32))
	}
	if err != nil {
		slog.Error("app sign-in failed", "err", err)
		fail(w, http.StatusInternalServerError, "Something went wrong")
		return
	}
	send(w, http.StatusCreated, map[string]string{"token": token})
}

// ---------- agents ----------

// RequireAgent checks the access token of an MCP request, as a protected resource of the MCP
// authorization specification.
func (a *Auth) RequireAgent(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if a.issuer == nil {
			a.Require(next).ServeHTTP(w, r)
			return
		}
		challenge := fmt.Sprintf(`Bearer resource_metadata="%s/.well-known/oauth-protected-resource/mcp", scope="%s"`, a.base, strings.Join(mcpScopes, " "))
		raw := bearer(r)
		if raw == "" {
			w.Header().Set("WWW-Authenticate", challenge)
			fail(w, http.StatusUnauthorized, "MCP needs an access token: sign in with OAuth")
			return
		}
		t, err := a.issuer.verify(r.Context(), raw)
		switch {
		case errors.Is(err, errIssuerDown):
			w.Header().Set("Retry-After", "10")
			fail(w, http.StatusServiceUnavailable, "The sign-in service can't be reached right now")
			return
		case errors.Is(err, errNoGroup):
			fail(w, http.StatusForbidden, `This account isn't allowed to use this app (or the token lacks the "groups" scope)`)
			return
		case err != nil:
			w.Header().Set("WWW-Authenticate", challenge+`, error="invalid_token"`)
			fail(w, http.StatusUnauthorized, "The access token is invalid or has expired")
			return
		}
		u, err := a.store.UpsertUser(r.Context(), t.Subject, t.Name)
		if err != nil {
			slog.Error("agent sign-in failed", "err", err)
			fail(w, http.StatusInternalServerError, "Something went wrong")
			return
		}
		next.ServeHTTP(w, with(r, identity{user: u}))
	})
}

// Routes adds the public sign-in addresses.
func (a *Auth) Routes(mux *http.ServeMux) {
	mux.HandleFunc("GET /login", a.Login)
	mux.HandleFunc("GET "+callbackPath, a.Callback)
	mux.HandleFunc("GET /app-login", a.AppLogin)
	mux.HandleFunc("POST /app-login", a.AppLogin)
	mux.HandleFunc("POST /api/app-tokens", a.AppToken)
	if a.issuer == nil {
		return
	}
	resource := func(w http.ResponseWriter, _ *http.Request) { // RFC 9728
		send(w, http.StatusOK, map[string]any{"resource": a.base + "/mcp", "authorization_servers": []string{a.base}, "scopes_supported": mcpScopes,
			"bearer_methods_supported": []string{"header"}, "resource_name": "Car"})
	}
	mux.HandleFunc("GET /.well-known/oauth-protected-resource", resource)
	mux.HandleFunc("GET /.well-known/oauth-protected-resource/mcp", resource)
	mux.HandleFunc("GET /.well-known/oauth-authorization-server", a.metadata)
	mux.HandleFunc("POST /oauth/register", a.register)
}

// metadata describes the sign-in service under our name (RFC 8414), adding the client
// registration it lacks and many MCP clients need.
func (a *Auth) metadata(w http.ResponseWriter, _ *http.Request) {
	endpoint, _, err := a.issuer.discover()
	if err != nil {
		w.Header().Set("Retry-After", "10")
		fail(w, http.StatusServiceUnavailable, "The sign-in service can't be reached right now")
		return
	}
	send(w, http.StatusOK, map[string]any{"issuer": a.base, "authorization_endpoint": endpoint.AuthURL, "token_endpoint": endpoint.TokenURL,
		"registration_endpoint": a.base + "/oauth/register", "scopes_supported": mcpScopes, "response_types_supported": []string{"code"},
		"grant_types_supported": []string{"authorization_code", "refresh_token"}, "code_challenge_methods_supported": []string{"S256"},
		"token_endpoint_auth_methods_supported": []string{"none"}})
}

// register answers every registration (RFC 7591) with the public client the sign-in service
// already knows. That grants nothing: it only redirects to the addresses it has on file.
func (a *Auth) register(w http.ResponseWriter, r *http.Request) {
	var in struct {
		RedirectURIs []string `json:"redirect_uris"`
		ClientName   string   `json:"client_name"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 64<<10)).Decode(&in); err != nil || len(in.RedirectURIs) == 0 {
		send(w, http.StatusBadRequest, map[string]string{"error": "invalid_client_metadata", "error_description": "redirect_uris is missing"})
		return
	}
	send(w, http.StatusCreated, map[string]any{"client_id": a.issuer.cfg.ClientID, "client_name": in.ClientName, "redirect_uris": in.RedirectURIs,
		"grant_types": []string{"authorization_code", "refresh_token"}, "response_types": []string{"code"}, "token_endpoint_auth_method": "none", "scope": strings.Join(mcpScopes, " ")})
}
