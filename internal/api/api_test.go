package api

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"io"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
	"testing/fstest"
	"time"

	"github.com/modelcontextprotocol/go-sdk/mcp"

	"github.com/KanarekLife/car/internal/auth"
	"github.com/KanarekLife/car/internal/mcpserver"
	"github.com/KanarekLife/car/internal/pgtest"
	"github.com/KanarekLife/car/internal/store"
)

type client struct {
	t     *testing.T
	url   string
	token string
	http  *http.Client
}

func start(t *testing.T) *client {
	t.Helper()
	st, err := store.Open(context.Background(), pgtest.URL(t))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(st.Close)
	s := &Server{Store: st, Auth: auth.New(st, "http://localhost", nil), MCP: mcpserver.Handler(st, time.UTC), Base: "http://localhost", Zone: time.UTC,
		Static: fstest.MapFS{"index.html": {Data: []byte("<app>")}, "assets/a.js": {Data: []byte("js")}}}
	ts := httptest.NewServer(s.Handler())
	t.Cleanup(ts.Close)
	jar, _ := cookiejar.New(nil)
	return &client{t, ts.URL, "", &http.Client{Jar: jar, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}}
}

func (c *client) do(method, path string, body any, status int, out any) *http.Response {
	c.t.Helper()
	var r io.Reader
	switch b := body.(type) {
	case nil:
	case []byte:
		r = bytes.NewReader(b)
	case url.Values:
		r = strings.NewReader(b.Encode())
	default:
		raw, _ := json.Marshal(b)
		r = bytes.NewReader(raw)
	}
	req, _ := http.NewRequest(method, c.url+path, r)
	if _, ok := body.(url.Values); ok {
		req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	}
	if c.token != "" {
		req.Header.Set("Authorization", "Bearer "+c.token)
	}
	res, err := c.http.Do(req)
	if err != nil {
		c.t.Fatal(err)
	}
	defer res.Body.Close()
	raw, _ := io.ReadAll(res.Body)
	if res.StatusCode != status {
		c.t.Fatalf("%s %s: %d %s", method, path, res.StatusCode, raw)
	}
	if b, ok := out.(*[]byte); ok {
		*b = raw
	} else if out != nil {
		if err := json.Unmarshal(raw, out); err != nil {
			c.t.Fatalf("%s: %s", err, raw)
		}
	}
	return res
}

type syncAnswer struct {
	Results []syncResult
	Cars    []syncCar
}

type object = map[string]any

func (c *client) sync(cursors object, mutations ...object) (a syncAnswer) {
	c.t.Helper()
	c.do("POST", "/api/sync", object{"cursors": cursors, "mutations": mutations}, 200, &a)
	return a
}

var volvo = object{"id": "m1", "car_id": "c", "record_id": "c", "kind": "car", "patch": object{"name": "V60", "currency": "PLN", "distance_unit": "km",
	"volume_unit": "l", "initial_odometer": 1000, "purchase_date": "2026-01-01"}}

func TestSync(t *testing.T) {
	c := start(t)
	a := c.sync(nil, volvo,
		object{"id": "m2", "car_id": "c", "record_id": "r", "kind": "refueling", "patch": object{"date": "2026-02-01", "odometer": 1500, "volume": 40000, "total": 26000, "category": "diesel"}},
		object{"id": "m3", "car_id": "c", "record_id": "bad", "kind": "refueling", "patch": object{"date": "yesterday"}})
	if a.Results[0].Error != "" || a.Results[1].Error != "" || a.Results[2].Error == "" || len(a.Cars[0].Records) != 2 || a.Cars[0].Counter != 2 {
		t.Fatalf("%+v", a)
	}
	if a = c.sync(object{"c": 2}); len(a.Cars) != 1 || len(a.Cars[0].Records) != 0 || a.Cars[0].Reset {
		t.Fatalf("%+v", a)
	}
	if a = c.sync(object{"c": 99}); !a.Cars[0].Reset || len(a.Cars[0].Records) != 2 {
		t.Fatalf("%+v", a)
	}
	var r struct{ Odometer int64 }
	if c.do("GET", "/api/cars/c/report?today=2026-03-01", nil, 200, &r); r.Odometer != 1500 {
		t.Fatal(r)
	}
	c.do("GET", "/api/cars/other/report", nil, 404, nil)
	var pdf []byte
	if c.do("GET", "/api/cars/c/history.pdf?costs=1", nil, 200, &pdf); !bytes.HasPrefix(pdf, []byte("%PDF")) {
		t.Fatal("no PDF")
	}
}

func TestFilesAndBackup(t *testing.T) {
	c := start(t)
	c.sync(nil, volvo)
	page := []byte("<html><script>alert(1)</script>")
	c.do("PUT", "/api/cars/c/files/f1?name=../in%22voice.html", page, 204, nil)
	res := c.do("GET", "/api/cars/c/files/f1", nil, 200, nil)
	if d := res.Header.Get("Content-Disposition"); !strings.HasPrefix(d, "attachment") || strings.Contains(d, "..") {
		t.Fatal("an uploaded page would open:", d)
	}
	a := c.sync(nil, object{"id": "m2", "car_id": "c", "record_id": "s", "kind": "service", "patch": object{"title": "Oil", "date": "2026-02-01", "attachments": []object{{"id": "f1", "name": "invoice.html"}}}})
	if a.Results[0].Error != "" {
		t.Fatal(a.Results)
	}
	var zip []byte
	c.do("GET", "/api/backup.zip", nil, 200, &zip)
	var res2 struct {
		Format string
		Cars   []string
	}
	c.do("POST", "/api/import", zip, 200, &res2)
	if a = c.sync(nil); len(a.Cars) != 1 {
		t.Fatal("a preview stored something")
	}
	c.do("POST", "/api/import?apply=1", zip, 200, &res2)
	if a = c.sync(nil); len(a.Cars) != 2 || res2.Cars[0] != "V60" {
		t.Fatalf("%+v", a)
	}
	var restored []byte
	if c.do("GET", "/api/cars/"+a.Cars[1].ID+"/files/f1", nil, 200, &restored); !bytes.Equal(restored, page) {
		t.Fatal("the attachment was lost")
	}
}

func TestPhoneSignIn(t *testing.T) {
	c := start(t)
	c.sync(nil, volvo)
	verifier := strings.Repeat("v", 50)
	sum := sha256.Sum256([]byte(verifier))
	form := url.Values{"code_challenge": {base64.RawURLEncoding.EncodeToString(sum[:])}, "state": {"s"}, "device_name": {"<b>Pixel"}}
	var page []byte
	if c.do("GET", "/app-login?"+form.Encode(), nil, 200, &page); bytes.Contains(page, []byte("<b>Pixel")) {
		t.Fatal("the device name is not escaped")
	}
	form.Set("decision", "allow")
	code := func() string {
		to, _ := url.Parse(c.do("POST", "/app-login", form, 303, nil).Header.Get("Location"))
		if to.Scheme != "carapp" || to.Query().Get("state") != "s" {
			t.Fatal(to)
		}
		return to.Query().Get("code")
	}
	first := code()
	c.do("POST", "/api/app-tokens", object{"code": first, "code_verifier": strings.Repeat("x", 50)}, 400, nil)
	c.do("POST", "/api/app-tokens", object{"code": first, "code_verifier": verifier}, 400, nil) // used up
	var out struct{ Token string }
	c.do("POST", "/api/app-tokens", object{"code": code(), "code_verifier": verifier}, 201, &out)
	c.token = out.Token
	if a := c.sync(nil); len(a.Cars) != 1 {
		t.Fatalf("%+v", a)
	}
	var me struct{ Device string }
	c.do("GET", "/api/me", nil, 200, &me)
	c.do("DELETE", "/api/devices/"+me.Device, nil, 204, nil)
	c.do("GET", "/api/me", nil, 401, nil)
}

func TestOtherSitesAndPages(t *testing.T) {
	c := start(t)
	req, _ := http.NewRequest("POST", c.url+"/api/sync", strings.NewReader("{}"))
	req.Header.Set("Sec-Fetch-Site", "cross-site")
	if res, err := c.http.Do(req); err != nil || res.StatusCode != http.StatusForbidden {
		t.Fatal(res, err)
	}
	var body []byte
	if c.do("GET", "/car/x/costs", nil, 200, &body); string(body) != "<app>" {
		t.Fatalf("%s", body)
	}
	c.do("GET", "/assets/a.js", nil, 200, nil)
	c.do("GET", "/assets/gone.js", nil, 404, nil)
	c.do("GET", "/api/nothing", nil, 404, nil)
	c.do("GET", "/healthz", nil, 200, nil)
	c.do("GET", "/readyz", nil, 200, nil)
}

func TestMCP(t *testing.T) {
	c := start(t)
	c.sync(nil, volvo)
	ctx := context.Background()
	session, err := mcp.NewClient(&mcp.Implementation{Name: "test", Version: "1"}, nil).Connect(ctx, &mcp.StreamableClientTransport{Endpoint: c.url + "/mcp", DisableStandaloneSSE: true}, nil)
	if err != nil {
		t.Fatal(err)
	}
	defer session.Close()
	call := func(name string, args object, ok bool) (v object) {
		t.Helper()
		res, err := session.CallTool(ctx, &mcp.CallToolParams{Name: name, Arguments: args})
		if err != nil {
			t.Fatal(name, err)
		}
		text := res.Content[0].(*mcp.TextContent).Text
		if res.IsError == ok {
			t.Fatal(name, text)
		}
		json.Unmarshal([]byte(text), &v)
		return v
	}
	call("list_cars", nil, true)
	id := call("add_refueling", object{"car_id": "c", "date": "2026-02-01", "odometer": 1500, "volume": 42.61, "total": 267.95, "category": "diesel"}, true)["record_id"]
	a := c.sync(object{"c": 1})
	if s := string(a.Cars[0].Records[0].Data); !strings.Contains(s, `"total":26795`) || !strings.Contains(s, `"volume":42610`) {
		t.Fatal(s)
	}
	v := call("update_record", object{"car_id": "c", "record_id": id, "fields": object{"total": 300.5, "station": "Orlen"}}, true)
	if v["data"].(object)["total"] != 300.5 {
		t.Fatal(v)
	}
	call("update_record", object{"car_id": "c", "record_id": "c", "fields": object{"name": "Mine now"}}, false)
	call("add_cost", object{"car_id": "c", "title": "x", "date": "2026-02-30", "amount": 1, "category": "other"}, false)
	r := call("add_reminder", object{"car_id": "c", "title": "Oil", "after_distance": 15000}, true)["record_id"]
	call("add_service", object{"car_id": "c", "title": "Oil", "date": "2026-03-01", "odometer": 2000, "amount": 400, "reminder_id": r, "parts": []object{{"name": "Filter", "price": 45.5}}}, true)
	o := call("get_car_overview", object{"car_id": "c"}, true)
	if o["deadlines"].([]any)[0].(object)["due_odometer"] != 17000.0 {
		t.Fatal(o["deadlines"])
	}
	changes := call("list_changes", object{"car_id": "c"}, true)["changes"].([]any)
	last := changes[len(changes)-1].(object)
	call("undo_change", object{"car_id": "c", "change_id": last["id"]}, false) // a person's
	call("undo_change", object{"car_id": "c", "change_id": changes[0].(object)["id"]}, true)
	if n := call("list_records", object{"car_id": "c", "kind": "refueling"}, true)["total"]; n != 1.0 {
		t.Fatal(n)
	}
	call("get_monthly_costs", object{"car_id": "c"}, true)
	call("list_records", object{"car_id": "other", "kind": "cost"}, false)
}

func TestAndroidDownload(t *testing.T) {
	c := start(t)
	if to := c.do("GET", "/android", nil, http.StatusFound, nil).Header.Get("Location"); to != apkURL {
		t.Fatal(to)
	}
}
