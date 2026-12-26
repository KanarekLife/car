package auth

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net/http"
	"net/url"
	"os"
	"slices"
	"strings"
	"sync"
	"time"

	"github.com/coreos/go-oidc/v3/oidc"
	"golang.org/x/oauth2"
)

// OIDCConfig is the OpenID Connect issuer people and agents sign in with. The app is a
// public client (PKCE, no secret).
type OIDCConfig struct {
	Issuer   string
	ClientID string
	Group    string // only members of this group (claim "groups") get in
}

// OIDCFromEnv reads OIDC_ISSUER, OIDC_CLIENT_ID and OIDC_GROUP; nil when none
// is set. Setting only some is an error: a typo must not leave the app open.
func OIDCFromEnv() (*OIDCConfig, error) {
	c := &OIDCConfig{Issuer: os.Getenv("OIDC_ISSUER"), ClientID: os.Getenv("OIDC_CLIENT_ID"), Group: os.Getenv("OIDC_GROUP")}
	if *c == (OIDCConfig{}) {
		return nil, nil
	}
	return c, c.validate()
}

func (c OIDCConfig) validate() error {
	if c.Issuer == "" || c.ClientID == "" || c.Group == "" {
		return errors.New("sign-in needs all of OIDC_ISSUER, OIDC_CLIENT_ID and OIDC_GROUP")
	}
	u, err := url.Parse(c.Issuer)
	if err != nil || u.Host == "" || (u.Scheme != "https" && !(u.Scheme == "http" && IsLoopback(u.Hostname()))) {
		return fmt.Errorf("OIDC_ISSUER must be an https address, not %q", c.Issuer)
	}
	return nil
}

// Errors of verify. Anything else means the token is no good.
var (
	errIssuerDown = errors.New("the sign-in service can't be reached right now")
	errNoGroup    = errors.New("not a member of the required group")
)

// Tokens are only accepted with a signature made by a private key.
var signingAlgs = []string{
	oidc.RS256, oidc.RS384, oidc.RS512, oidc.PS256, oidc.PS384, oidc.PS512, oidc.ES256, oidc.ES384, oidc.ES512, oidc.EdDSA,
}

const (
	issuerTimeout  = 10 * time.Second
	discoveryRetry = 5 * time.Second
	keysMinAge     = 10 * time.Second
)

// issuer talks to the OpenID Connect issuer. Its configuration is fetched when first
// needed, so the app starts (and stays closed) while the issuer is down.
type issuer struct {
	cfg    OIDCConfig
	client *http.Client

	mu       sync.Mutex
	endpoint oauth2.Endpoint
	keys     oidc.KeySet // nil until discovered
	failedAt time.Time
}

func newIssuer(cfg OIDCConfig) *issuer {
	return &issuer{cfg: cfg, client: &http.Client{Timeout: issuerTimeout}}
}

// discover returns the issuer's endpoints and keys, or errIssuerDown.
func (i *issuer) discover() (oauth2.Endpoint, oidc.KeySet, error) {
	i.mu.Lock()
	defer i.mu.Unlock()
	if i.keys != nil {
		return i.endpoint, i.keys, nil
	}
	if time.Since(i.failedAt) < discoveryRetry {
		return oauth2.Endpoint{}, nil, errIssuerDown
	}
	// Not the request's context: others wait for the same answer.
	ctx := oidc.ClientContext(context.Background(), i.client)
	provider, err := oidc.NewProvider(ctx, i.cfg.Issuer)
	var meta struct {
		JWKS string `json:"jwks_uri"`
	}
	if err == nil {
		err = provider.Claims(&meta)
	}
	if err == nil && (meta.JWKS == "" || provider.Endpoint().AuthURL == "" || provider.Endpoint().TokenURL == "") {
		err = errors.New("incomplete configuration")
	}
	if err != nil {
		i.failedAt = time.Now()
		slog.Error("issuer discovery failed", "err", err)
		return oauth2.Endpoint{}, nil, errIssuerDown
	}
	keysClient := &http.Client{Timeout: issuerTimeout, Transport: &keysTransport{}}
	i.endpoint = provider.Endpoint()
	i.endpoint.AuthStyle = oauth2.AuthStyleInParams
	i.keys = oidc.NewRemoteKeySet(oidc.ClientContext(context.Background(), keysClient), meta.JWKS)
	return i.endpoint, i.keys, nil
}

// token is what is used of a verified token.
type token struct {
	Subject string
	Nonce   string
	Name    string
}

// verify checks a JWT of the issuer (an ID token or an access token): signature, issuer,
// audience, expiry and group.
func (i *issuer) verify(ctx context.Context, raw string) (token, error) {
	_, keys, err := i.discover()
	if err != nil {
		return token{}, err
	}
	recorded := &recordingKeys{KeySet: keys}
	verifier := oidc.NewVerifier(i.cfg.Issuer, recorded, &oidc.Config{ClientID: i.cfg.ClientID, SupportedSigningAlgs: signingAlgs})
	t, err := verifier.Verify(ctx, raw)
	if recorded.down {
		return token{}, errIssuerDown
	}
	if err != nil {
		return token{}, err
	}
	out := token{Subject: t.Subject, Nonce: t.Nonce}
	var claims struct {
		Groups   []string `json:"groups"`
		Name     string   `json:"name"`
		Username string   `json:"preferred_username"`
	}
	err = t.Claims(&claims)
	out.Name = cmp.Or(claims.Name, claims.Username)
	if err != nil || !slices.Contains(claims.Groups, i.cfg.Group) {
		return out, errNoGroup
	}
	return out, nil
}

// recordingKeys remembers whether a verification failed for lack of the issuer's keys,
// which go-oidc only tells in the error's text.
type recordingKeys struct {
	oidc.KeySet
	down bool
}

func (k *recordingKeys) VerifySignature(ctx context.Context, jwt string) ([]byte, error) {
	payload, err := k.KeySet.VerifySignature(ctx, jwt)
	k.down = err != nil && strings.HasPrefix(err.Error(), "fetching keys") && !errors.Is(err, errKeysFresh)
	return payload, err
}

var errKeysFresh = errors.New("the keys were fetched just now")

// keysTransport limits how often the issuer's keys are fetched: go-oidc asks for them
// again for every token signed with an unknown key, so anyone could make us flood the issuer.
type keysTransport struct {
	mu   sync.Mutex
	last time.Time
	err  error
}

func (t *keysTransport) RoundTrip(req *http.Request) (*http.Response, error) {
	t.mu.Lock()
	defer t.mu.Unlock()
	if time.Since(t.last) < keysMinAge {
		if t.err != nil {
			return nil, t.err
		}
		return nil, errKeysFresh
	}
	res, err := http.DefaultTransport.RoundTrip(req)
	t.last, t.err = time.Now(), err
	if err == nil && res.StatusCode != http.StatusOK {
		t.err = fmt.Errorf("HTTP %d", res.StatusCode)
	}
	return res, err
}
