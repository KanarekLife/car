// Package api is the HTTP API of the web and Android apps. Both keep a copy of their cars
// and exchange changes through /api/sync (docs/adr/0001).
package api

import (
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"log/slog"
	"mime"
	"net/http"
	"path"
	"strconv"
	"strings"
	"time"

	"github.com/KanarekLife/car/internal/auth"
	"github.com/KanarekLife/car/internal/car"
	"github.com/KanarekLife/car/internal/importer"
	"github.com/KanarekLife/car/internal/pdf"
	"github.com/KanarekLife/car/internal/store"
	"github.com/KanarekLife/car/internal/version"
)

const (
	maxSync   = 16 << 20
	maxFile   = 20 << 20
	maxImport = 200 << 20
	inviteAge = 7 * 24 * time.Hour
)

// Server answers HTTP requests.
type Server struct {
	Store  *store.Store
	Auth   *auth.Auth
	MCP    http.Handler
	Static fs.FS // the built web app
	Base   string
	Zone   *time.Location // for "today" when a client doesn't say
}

// userError is an error whose text is for the user.
type userError struct {
	status int
	text   string
}

func (e userError) Error() string { return e.text }

func bad(format string, a ...any) error {
	return userError{http.StatusBadRequest, fmt.Sprintf(format, a...)}
}

type handler func(w http.ResponseWriter, r *http.Request) error

func (h handler) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if err := h(w, r); err != nil {
		status, text := explain(err)
		if status == http.StatusInternalServerError {
			slog.Error("request failed", "method", r.Method, "path", r.URL.Path, "err", err)
		}
		send(w, status, map[string]string{"error": text})
	}
}

func explain(err error) (int, string) {
	var user userError
	var invalid store.InvalidError
	var large *http.MaxBytesError
	switch {
	case errors.As(err, &user):
		return user.status, user.text
	case errors.As(err, &invalid):
		return http.StatusUnprocessableEntity, invalid.Error()
	case errors.As(err, &large):
		return http.StatusRequestEntityTooLarge, "This is too large"
	case errors.Is(err, store.ErrNotFound):
		return http.StatusNotFound, "Not found"
	case errors.Is(err, store.ErrForbidden):
		return http.StatusForbidden, "You are not allowed to do this"
	case errors.Is(err, store.ErrConflict):
		return http.StatusConflict, strings.TrimPrefix(err.Error(), store.ErrConflict.Error()+": ")
	}
	return http.StatusInternalServerError, "Something went wrong"
}

func send(w http.ResponseWriter, status int, v any) error {
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	return ignore(json.NewEncoder(w).Encode(v)) // a client that went away is no error
}

func ignore(error) error { return nil }

func read(w http.ResponseWriter, r *http.Request, limit int64, v any) error {
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, limit)).Decode(v); err != nil {
		var large *http.MaxBytesError
		if errors.As(err, &large) {
			return err
		}
		return bad("The request is broken")
	}
	return nil
}

// apkURL is the app of the newest GitHub release (.github/workflows/android.yml).
const apkURL = "https://github.com/KanarekLife/car/releases/latest/download/car.apk"

// Handler is the whole site.
func (s *Server) Handler() http.Handler {
	api := http.NewServeMux()
	for route, h := range map[string]handler{
		"GET /api/me":                            s.me,
		"PUT /api/me/prefs":                      s.setPrefs,
		"GET /api/devices":                       s.devices,
		"DELETE /api/devices/{id}":               s.deleteDevice,
		"POST /api/sync":                         s.sync,
		"GET /api/cars/deleted":                  s.deletedCars,
		"POST /api/cars/{car}/restore":           s.restoreCar,
		"GET /api/cars/{car}/report":             s.report,
		"GET /api/cars/{car}/expenses":           s.expenses,
		"GET /api/cars/{car}/history.pdf":        s.history,
		"GET /api/cars/{car}/changes":            s.changes,
		"POST /api/cars/{car}/changes/{id}/undo": s.undo,
		"GET /api/cars/{car}/members":            s.members,
		"PUT /api/cars/{car}/members/{user}":     s.setMember,
		"DELETE /api/cars/{car}/members/{user}":  s.deleteMember,
		"POST /api/cars/{car}/invites":           s.invite,
		"GET /api/invites/{code}":                s.getInvite,
		"POST /api/invites/{code}":               s.acceptInvite,
		"PUT /api/cars/{car}/files/{id}":         s.putFile,
		"GET /api/cars/{car}/files/{id}":         s.getFile,
		"POST /api/import":                       s.importFile,
		"GET /api/backup.zip":                    s.backup,
	} {
		api.Handle(route, h)
	}
	api.HandleFunc("POST /api/logout", s.Auth.Logout)
	api.Handle("/api/", handler(func(http.ResponseWriter, *http.Request) error { return store.ErrNotFound }))

	site := http.NewServeMux()
	s.Auth.Routes(site)
	site.Handle("/api/", s.Auth.Require(api))
	site.Handle("/", s.spa())
	// Other sites' pages must not be able to use a visitor's session.
	guarded := http.NewCrossOriginProtection().Handler(site)

	root := http.NewServeMux()
	root.HandleFunc("GET /healthz", func(w http.ResponseWriter, _ *http.Request) { io.WriteString(w, "ok") })
	root.HandleFunc("GET /readyz", func(w http.ResponseWriter, r *http.Request) {
		if err := s.Store.Ping(r.Context()); err != nil {
			http.Error(w, "database unavailable", http.StatusServiceUnavailable)
			return
		}
		io.WriteString(w, "ok")
	})
	// Always the newest app, without signing in.
	root.Handle("GET /android", http.RedirectHandler(apkURL, http.StatusFound))
	root.Handle("/mcp", s.Auth.RequireAgent(s.MCP))
	root.Handle("/", guarded)
	return headers(root)
}

func headers(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		h := w.Header()
		h.Set("X-Content-Type-Options", "nosniff")
		h.Set("X-Frame-Options", "DENY")
		h.Set("Referrer-Policy", "same-origin")
		h.Set("X-App-Version", version.Version)
		h.Set("Content-Security-Policy", "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'")
		next.ServeHTTP(w, r)
	})
}

// spa serves the web app; addresses it doesn't know are pages of the app.
func (s *Server) spa() http.Handler {
	files := http.FileServerFS(s.Static)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		p := strings.TrimPrefix(path.Clean(r.URL.Path), "/")
		if _, err := fs.Stat(s.Static, p); err != nil || p == "" || p == "." {
			if path.Ext(p) != "" {
				http.NotFound(w, r)
				return
			}
			r = r.Clone(r.Context())
			r.URL.Path = "/"
		}
		w.Header().Set("Cache-Control", "no-cache")
		if strings.HasPrefix(p, "assets/") {
			w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
		}
		files.ServeHTTP(w, r)
	})
}

// ---------- account ----------

func (s *Server) me(w http.ResponseWriter, r *http.Request) error {
	return send(w, http.StatusOK, map[string]any{"user": auth.User(r.Context()), "device": auth.Device(r.Context()), "version": version.Version, "url": s.Base})
}

func (s *Server) setPrefs(w http.ResponseWriter, r *http.Request) error {
	var prefs map[string]any
	if err := read(w, r, 64<<10, &prefs); err != nil {
		return err
	}
	raw, err := json.Marshal(prefs)
	if err != nil {
		return err
	}
	if err := s.Store.SetPrefs(r.Context(), auth.User(r.Context()).ID, raw); err != nil {
		return err
	}
	return send(w, http.StatusOK, prefs)
}

func (s *Server) devices(w http.ResponseWriter, r *http.Request) error {
	list, err := s.Store.Devices(r.Context(), auth.User(r.Context()).ID)
	if err != nil {
		return err
	}
	return send(w, http.StatusOK, list)
}

func (s *Server) deleteDevice(w http.ResponseWriter, r *http.Request) error {
	return done(w, s.Store.DeleteDevice(r.Context(), auth.User(r.Context()).ID, r.PathValue("id")))
}

func done(w http.ResponseWriter, err error) error {
	if err == nil {
		w.WriteHeader(http.StatusNoContent)
	}
	return err
}

// ---------- sync ----------

type syncResult struct {
	ID    string `json:"id"`
	Error string `json:"error,omitempty"` // refused for good; the client drops or fixes it
}

type syncCar struct {
	store.CarInfo
	Reset   bool           `json:"reset,omitempty"` // forget what you have of this car
	Records []store.Record `json:"records"`
}

// sync applies the client's changes in order, then answers with everything that is new to
// it. Cars missing from the answer are gone.
func (s *Server) sync(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Cursors   map[string]int64 `json:"cursors"`
		Mutations []store.Mutation `json:"mutations"`
	}
	if err := read(w, r, maxSync, &in); err != nil {
		return err
	}
	ctx, user, source := r.Context(), auth.User(r.Context()).ID, store.SourceWeb
	if auth.Device(ctx) != "" {
		source = store.SourceAndroid
	}
	results := []syncResult{}
	for _, m := range in.Mutations {
		res := syncResult{ID: m.ID}
		if _, err := s.Store.Apply(ctx, user, source, m); err != nil {
			status, text := explain(err)
			if status == http.StatusInternalServerError {
				return err // try again later, from the start: applied ones are recognised
			}
			res.Error = text
		}
		results = append(results, res)
	}
	infos, err := s.Store.Cars(ctx, user)
	if err != nil {
		return err
	}
	cars := []syncCar{}
	for _, c := range infos {
		out := syncCar{CarInfo: c}
		since, known := in.Cursors[c.ID]
		if since > c.Counter { // the database went back to an older backup
			since, out.Reset = 0, true
		}
		if !known || since < c.Counter {
			if out.Records, err = s.Store.RecordsSince(ctx, c.ID, since); err != nil {
				return err
			}
			for _, x := range out.Records {
				out.Counter = max(out.Counter, x.Seq)
			}
		}
		if out.Records == nil {
			out.Records = []store.Record{}
		}
		cars = append(cars, out)
	}
	return send(w, http.StatusOK, map[string]any{"results": results, "cars": cars})
}

func (s *Server) deletedCars(w http.ResponseWriter, r *http.Request) error {
	list, err := s.Store.DeletedCars(r.Context(), auth.User(r.Context()).ID)
	if err != nil {
		return err
	}
	return send(w, http.StatusOK, list)
}

func (s *Server) restoreCar(w http.ResponseWriter, r *http.Request) error {
	return done(w, s.Store.RestoreCar(r.Context(), auth.User(r.Context()).ID, r.PathValue("car")))
}

// ---------- reports ----------

func (s *Server) today(r *http.Request) string {
	if t, err := time.Parse(time.DateOnly, r.URL.Query().Get("today")); err == nil {
		return t.Format(time.DateOnly)
	}
	return time.Now().In(s.Zone).Format(time.DateOnly)
}

func (s *Server) load(r *http.Request) (*car.Data, error) {
	d, _, err := s.Store.Load(r.Context(), auth.User(r.Context()).ID, r.PathValue("car"))
	return d, err
}

func (s *Server) report(w http.ResponseWriter, r *http.Request) error {
	d, err := s.load(r)
	if err != nil {
		return err
	}
	return send(w, http.StatusOK, d.Make(s.today(r), car.Options{Guess: r.URL.Query().Get("guess") == "1"}))
}

func (s *Server) expenses(w http.ResponseWriter, r *http.Request) error {
	d, err := s.load(r)
	if err != nil {
		return err
	}
	today := s.today(r)
	return send(w, http.StatusOK, d.Expenses(today, d.Make(today, car.Options{Guess: r.URL.Query().Get("guess") == "1"}).Consumption))
}

func (s *Server) history(w http.ResponseWriter, r *http.Request) error {
	d, err := s.load(r)
	if err != nil {
		return err
	}
	q := r.URL.Query()
	var b strings.Builder
	if err := pdf.Write(&b, d, d.Make(s.today(r), car.Options{}), pdf.Options{Costs: q.Get("costs") == "1", Fuel: q.Get("fuel") == "1"}); err != nil {
		return err
	}
	attachment(w, "application/pdf", d.Car.Name+" history.pdf")
	_, err = io.WriteString(w, b.String())
	return ignore(err)
}

func attachment(w http.ResponseWriter, kind, name string) {
	w.Header().Set("Content-Type", kind)
	w.Header().Set("Cache-Control", "no-store")
	w.Header().Set("Content-Disposition", mime.FormatMediaType("attachment", map[string]string{"filename": strings.Map(func(c rune) rune {
		if c < 0x20 || strings.ContainsRune(`/\:*?"<>|`, c) {
			return '_'
		}
		return c
	}, name)}))
}

// ---------- change log ----------

func (s *Server) changes(w http.ResponseWriter, r *http.Request) error {
	before, _ := strconv.ParseInt(r.URL.Query().Get("before"), 10, 64)
	list, err := s.Store.Changes(r.Context(), auth.User(r.Context()).ID, r.PathValue("car"), before, 50)
	if err != nil {
		return err
	}
	return send(w, http.StatusOK, list)
}

func (s *Server) undo(w http.ResponseWriter, r *http.Request) error {
	id, err := strconv.ParseInt(r.PathValue("id"), 10, 64)
	if err != nil {
		return store.ErrNotFound
	}
	source := store.SourceWeb
	if auth.Device(r.Context()) != "" {
		source = store.SourceAndroid
	}
	rec, err := s.Store.Undo(r.Context(), auth.User(r.Context()).ID, source, r.PathValue("car"), id, "")
	if err != nil {
		return err
	}
	return send(w, http.StatusOK, rec)
}

// ---------- sharing ----------

func (s *Server) members(w http.ResponseWriter, r *http.Request) error {
	list, err := s.Store.Members(r.Context(), auth.User(r.Context()).ID, r.PathValue("car"))
	if err != nil {
		return err
	}
	return send(w, http.StatusOK, list)
}

func (s *Server) setMember(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Role string `json:"role"`
	}
	if err := read(w, r, 1<<10, &in); err != nil {
		return err
	}
	if in.Role != "owner" && in.Role != "editor" && in.Role != "viewer" {
		return bad("The role must be owner, editor or viewer")
	}
	return done(w, s.Store.SetMember(r.Context(), auth.User(r.Context()).ID, r.PathValue("car"), r.PathValue("user"), in.Role))
}

func (s *Server) deleteMember(w http.ResponseWriter, r *http.Request) error {
	return done(w, s.Store.SetMember(r.Context(), auth.User(r.Context()).ID, r.PathValue("car"), r.PathValue("user"), ""))
}

func (s *Server) invite(w http.ResponseWriter, r *http.Request) error {
	var in struct {
		Role string `json:"role"`
	}
	if err := read(w, r, 1<<10, &in); err != nil {
		return err
	}
	if in.Role != "editor" && in.Role != "viewer" {
		return bad("The role must be editor or viewer")
	}
	code, expires := auth.Secret(), time.Now().Add(inviteAge)
	if err := s.Store.AddInvite(r.Context(), auth.User(r.Context()).ID, r.PathValue("car"), auth.Hash(code), in.Role, expires); err != nil {
		return err
	}
	return send(w, http.StatusCreated, map[string]any{"url": s.Base + "/invite/" + code, "expires_at": expires})
}

func (s *Server) getInvite(w http.ResponseWriter, r *http.Request) error {
	i, err := s.Store.GetInvite(r.Context(), auth.Hash(r.PathValue("code")))
	if err != nil {
		return err
	}
	return send(w, http.StatusOK, i)
}

func (s *Server) acceptInvite(w http.ResponseWriter, r *http.Request) error {
	id, err := s.Store.AcceptInvite(r.Context(), auth.User(r.Context()).ID, auth.Hash(r.PathValue("code")))
	if err != nil {
		return err
	}
	return send(w, http.StatusOK, map[string]string{"car_id": id})
}

// ---------- files ----------

// Kinds of attachments that may open in the browser. Anything else is only downloaded, so
// that an uploaded page can't act as this site.
var inline = map[string]bool{"image/jpeg": true, "image/png": true, "image/webp": true, "application/pdf": true}

func (s *Server) putFile(w http.ResponseWriter, r *http.Request) error {
	id := r.PathValue("id")
	if !store.ValidID(id) {
		return bad("This is not a valid id")
	}
	data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxFile))
	if err != nil {
		return err
	}
	if len(data) == 0 {
		return bad("The file is empty")
	}
	kind, _, _ := mime.ParseMediaType(http.DetectContentType(data)) // not what the client claims
	name := []rune(path.Base(strings.ReplaceAll(r.URL.Query().Get("name"), "\\", "/")))
	return done(w, s.Store.AddFile(r.Context(), auth.User(r.Context()).ID, r.PathValue("car"), id,
		store.File{Name: string(name[:min(len(name), 200)]), Mime: kind, Data: data}))
}

func (s *Server) getFile(w http.ResponseWriter, r *http.Request) error {
	f, err := s.Store.GetFile(r.Context(), auth.User(r.Context()).ID, r.PathValue("car"), r.PathValue("id"))
	if err != nil {
		return err
	}
	attachment(w, f.Mime, f.Name)
	if inline[f.Mime] {
		w.Header().Set("Content-Disposition", strings.Replace(w.Header().Get("Content-Disposition"), "attachment", "inline", 1))
	}
	w.Header().Set("Cache-Control", "private, max-age=31536000, immutable")
	_, err = w.Write(f.Data)
	return ignore(err)
}

// ---------- import and backup ----------

// importFile says what a file contains, and stores it with ?apply=1.
func (s *Server) importFile(w http.ResponseWriter, r *http.Request) error {
	data, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxImport))
	if err != nil {
		return err
	}
	q, user := r.URL.Query(), auth.User(r.Context()).ID
	o := importer.Options{Currency: q.Get("currency"), Zone: s.Zone, CarID: q.Get("car")}
	if z, err := time.LoadLocation(q.Get("zone")); err == nil && q.Get("zone") != "" {
		o.Zone = z
	}
	if o.CarID != "" {
		if o.Existing, _, err = s.Store.Load(r.Context(), user, o.CarID); err != nil {
			return err
		}
	}
	res, err := importer.Read(data, o)
	if err != nil {
		return bad("%s", err)
	}
	if q.Get("apply") == "1" {
		// Files belong to cars and are named by other records: cars, files, the rest.
		var cars, rest []store.Mutation
		for _, m := range res.Mutations {
			if m.Kind == car.KindCar {
				cars = append(cars, m)
			} else {
				rest = append(rest, m)
			}
		}
		if err := s.Store.ApplyAll(r.Context(), user, store.SourceImport, cars); err != nil {
			return err
		}
		for _, f := range res.Files {
			if err := s.Store.AddFile(r.Context(), user, f.CarID, f.ID, f.File); err != nil {
				return err
			}
		}
		if err := s.Store.ApplyAll(r.Context(), user, store.SourceImport, rest); err != nil {
			return err
		}
	}
	return send(w, http.StatusOK, res)
}

func (s *Server) backup(w http.ResponseWriter, r *http.Request) error {
	ctx, user := r.Context(), auth.User(r.Context()).ID
	cars, err := s.Store.Cars(ctx, user)
	if err != nil {
		return err
	}
	records := []car.Record{}
	for _, c := range cars {
		_, list, err := s.Store.Load(ctx, user, c.ID)
		if err != nil {
			return err
		}
		for _, x := range list {
			records = append(records, x.Record)
		}
	}
	attachment(w, "application/zip", "Car "+s.today(r)+".zip")
	if err := importer.WriteBackup(w, records, func(carID, id string) (store.File, error) { return s.Store.GetFile(ctx, user, carID, id) }); err != nil {
		slog.Error("backup failed", "err", err)
		panic(http.ErrAbortHandler) // cut it off: a short file must not look complete
	}
	return nil
}
