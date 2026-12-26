package api

import (
	"context"
	"crypto/rand"
	"crypto/rsa"
	"encoding/json"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"testing/fstest"
	"time"

	"github.com/go-jose/go-jose/v4"

	"github.com/KanarekLife/car/internal/auth"
	"github.com/KanarekLife/car/internal/mcpserver"
	"github.com/KanarekLife/car/internal/pgtest"
	"github.com/KanarekLife/car/internal/store"
)

// issuer is a sign-in service that signs whatever claims a test asks for.
type issuer struct {
	url    string
	key    *rsa.PrivateKey
	claims map[string]any // of the next ID token
}

func (i *issuer) sign(t *testing.T, key *rsa.PrivateKey, change map[string]any) string {
	t.Helper()
	claims := map[string]any{"iss": i.url, "aud": "car", "sub": "ann", "name": "Ann", "groups": []string{"car-users"}, "exp": time.Now().Add(time.Hour).Unix(), "iat": time.Now().Unix()}
	for k, v := range change {
		claims[k] = v
	}
	s, err := jose.NewSigner(jose.SigningKey{Algorithm: jose.RS256, Key: jose.JSONWebKey{Key: key, KeyID: "k"}}, nil)
	if err != nil {
		t.Fatal(err)
	}
	raw, _ := json.Marshal(claims)
	sig, err := s.Sign(raw)
	if err != nil {
		t.Fatal(err)
	}
	out, _ := sig.CompactSerialize()
	return out
}

func startOIDC(t *testing.T) (*client, *issuer) {
	t.Helper()
	i := &issuer{}
	i.key, _ = rsa.GenerateKey(rand.Reader, 2048)
	mux := http.NewServeMux()
	mux.HandleFunc("/.well-known/openid-configuration", func(w http.ResponseWriter, _ *http.Request) {
		json.NewEncoder(w).Encode(map[string]any{"issuer": i.url, "authorization_endpoint": i.url + "/authorize", "token_endpoint": i.url + "/token", "jwks_uri": i.url + "/keys"})
	})
	mux.HandleFunc("/keys", func(w http.ResponseWriter, _ *http.Request) {
		json.NewEncoder(w).Encode(jose.JSONWebKeySet{Keys: []jose.JSONWebKey{{Key: i.key.Public(), KeyID: "k", Algorithm: "RS256", Use: "sig"}}})
	})
	mux.HandleFunc("/token", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		if r.FormValue("code_verifier") == "" {
			http.Error(w, `{"error":"invalid_grant"}`, 400)
			return
		}
		json.NewEncoder(w).Encode(map[string]any{"access_token": "x", "token_type": "Bearer", "id_token": i.sign(t, i.key, i.claims)})
	})
	is := httptest.NewServer(mux)
	t.Cleanup(is.Close)
	i.url = is.URL
	st, err := store.Open(context.Background(), pgtest.URL(t))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(st.Close)
	var h http.Handler
	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { h.ServeHTTP(w, r) }))
	t.Cleanup(ts.Close)
	s := &Server{Store: st, Auth: auth.New(st, ts.URL, &auth.OIDCConfig{Issuer: i.url, ClientID: "car", Group: "car-users"}),
		MCP: mcpserver.Handler(st, time.UTC), Base: ts.URL, Zone: time.UTC, Static: fstest.MapFS{"index.html": {Data: []byte("<app>")}}}
	h = s.Handler()
	jar, _ := cookiejar.New(nil)
	return &client{t, ts.URL, "", &http.Client{Jar: jar, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}}, i
}

// begin starts a sign-in and returns what the sign-in service would get.
func (c *client) begin(next string) url.Values {
	to, err := url.Parse(c.do("GET", "/login?next="+url.QueryEscape(next), nil, 302, nil).Header.Get("Location"))
	if err != nil || to.Path != "/authorize" || to.Query().Get("code_challenge_method") != "S256" {
		c.t.Fatal(to, err)
	}
	return to.Query()
}

func callback(state string) string { return "/oauth/callback?code=c&state=" + url.QueryEscape(state) }

func TestBrowserSignIn(t *testing.T) {
	c, i := startOIDC(t)
	c.do("GET", "/api/me", nil, 401, nil)

	q := c.begin("/car/1")
	c.do("GET", callback("wrong"), nil, 400, nil)
	c.do("GET", callback(q.Get("state")), nil, 400, nil) // the attempt is used up

	q = c.begin("/")
	i.claims = map[string]any{"nonce": "another"}
	c.do("GET", callback(q.Get("state")), nil, 403, nil)

	q = c.begin("/")
	i.claims = map[string]any{"nonce": q.Get("nonce"), "groups": []string{"others"}}
	c.do("GET", callback(q.Get("state")), nil, 403, nil)
	c.do("GET", "/api/me", nil, 401, nil)

	q = c.begin("//evil.example")
	i.claims = map[string]any{"nonce": q.Get("nonce")}
	if to := c.do("GET", callback(q.Get("state")), nil, 302, nil).Header.Get("Location"); to != "/" {
		t.Fatal("open redirect:", to)
	}
	var me struct{ User struct{ Name string } }
	if c.do("GET", "/api/me", nil, 200, &me); me.User.Name != "Ann" {
		t.Fatal(me)
	}
	c.do("POST", "/api/logout", nil, 204, nil)
	c.do("GET", "/api/me", nil, 401, nil)
	c.do("GET", "/app-login?state=s&code_challenge="+strings.Repeat("a", 43), nil, 302, nil)
}

func TestAgentSignIn(t *testing.T) {
	c, i := startOIDC(t)
	other, _ := rsa.GenerateKey(rand.Reader, 2048)
	body := []byte(`{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}`)
	post := func(token string) *http.Response {
		req, _ := http.NewRequest("POST", c.url+"/mcp", strings.NewReader(string(body)))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Accept", "application/json, text/event-stream")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
		}
		res, err := c.http.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		res.Body.Close()
		return res
	}
	for name, x := range map[string]struct {
		token  string
		status int
	}{
		"none":     {"", 401},
		"good":     {i.sign(t, i.key, nil), 200},
		"forged":   {i.sign(t, other, nil), 401},
		"expired":  {i.sign(t, i.key, map[string]any{"exp": time.Now().Add(-time.Hour).Unix()}), 401},
		"audience": {i.sign(t, i.key, map[string]any{"aud": "flights"}), 401},
		"group":    {i.sign(t, i.key, map[string]any{"groups": []string{"x"}}), 403},
	} {
		res := post(x.token)
		if res.StatusCode != x.status {
			t.Errorf("%s: %d", name, res.StatusCode)
		}
		if x.status == 401 && !strings.Contains(res.Header.Get("WWW-Authenticate"), "/.well-known/oauth-protected-resource/mcp") {
			t.Errorf("%s: no challenge", name)
		}
	}
	// an agent's token opens nothing but /mcp
	c.token = i.sign(t, i.key, nil)
	c.do("GET", "/api/me", nil, 401, nil)
	c.token = ""
	var meta struct {
		Resource              string
		Registration_endpoint string
	}
	if c.do("GET", "/.well-known/oauth-protected-resource/mcp", nil, 200, &meta); meta.Resource != c.url+"/mcp" {
		t.Fatal(meta)
	}
	c.do("GET", "/.well-known/oauth-authorization-server", nil, 200, &meta)
	var reg struct{ Client_id string }
	if c.do("POST", "/oauth/register", object{"redirect_uris": []string{"https://claude.ai/api/mcp/auth_callback"}}, 201, &reg); meta.Registration_endpoint == "" || reg.Client_id != "car" {
		t.Fatal(meta, reg)
	}
}
