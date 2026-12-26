import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { Link, useNavigate } from "react-router";
import { api, setPrefs, sync, useStore, type Prefs, type Rec } from "../api";
import { NAMES } from "../fields";
import { num, today } from "../format";
import { Modal, useRun, useToast } from "../ui";

type Device = { id: string; name: string; app_version: string; last_used_at: string };
type Preview = { format: string; cars: string[]; counts: Record<string, number>; skipped: string[] };

export function Settings() {
  const { me, cars } = useStore();
  const prefs = me!.user.prefs;
  const run = useRun();
  const toast = useToast();
  const queries = useQueryClient();
  const devices = useQuery({ queryKey: ["devices"], queryFn: () => api<Device[]>("GET", "/devices") });
  const deleted = useQuery({ queryKey: ["deleted", cars.length], queryFn: () => api<Rec[]>("GET", "/cars/deleted") });
  const change = (p: Partial<Prefs>) => run(() => setPrefs(p));
  useEffect(() => {
    if (location.hash) document.getElementById(location.hash.slice(1))?.scrollIntoView();
  }, []);
  const select = (label: string, value: string, options: [string, string][], set: (v: string) => void) => (
    <label className="line">
      <span>{label}</span>
      <select value={value} onChange={(e) => set(e.target.value)}>
        {options.map(([v, l]) => (
          <option key={v} value={v}>
            {l}
          </option>
        ))}
      </select>
    </label>
  );
  const mcp = me!.url + "/mcp";
  const app = me!.url + "/android";
  return (
    <main className="page">
      <h1>Settings</h1>
      {select("Theme", prefs.theme ?? "", [["", "Same as the system"], ["light", "Light"], ["dark", "Dark"]], (v) => change({ theme: (v || undefined) as Prefs["theme"] }))}
      {select("Consumption", prefs.consumption ?? "", [["", "In the car's units"], ["l100", "l/100 km"], ["kml", "km/l"], ["mpg_us", "mpg (US)"], ["mpg_uk", "mpg (UK)"]], (v) => change({ consumption: v as Prefs["consumption"] }))}
      {select("Snooze deadlines for", String(prefs.snooze_days ?? 7), [["1", "1 day"], ["3", "3 days"], ["7", "7 days"], ["14", "14 days"], ["30", "30 days"]], (v) => change({ snooze_days: Number(v) }))}
      {cars.length > 1 && select("Open first", prefs.default_car ?? "", [["", "Any car"], ...cars.map((c) => [c.id, c.data.name] as [string, string])], (v) => change({ default_car: v || undefined }))}
      <label className="check">
        <input type="checkbox" checked={!!prefs.guess} onChange={(e) => change({ guess: e.target.checked || undefined })} />
        <span>
          Estimate refuelings you forgot to record
          <small>When a tank lasted much longer than usual, reports assume one refueling is missing</small>
        </span>
      </label>

      <h2>Cars</h2>
      {cars.map((c) => (
        <p key={c.id}>
          <Link to={`/car/${c.id}`}>{c.data.name}</Link>
        </p>
      ))}
      {deleted.data?.map((r) => (
        <div key={r.car_id} className="line">
          <span>{r.data.name}, deleted</span>
          <button disabled={run.busy} onClick={() => run(async () => (await api("POST", `/cars/${r.car_id}/restore`), await sync()))}>
            Restore
          </button>
        </div>
      ))}
      <Link className="button" to="/new">
        Add a car
      </Link>

      <Import />

      <h2>Backup</h2>
      <p>One file with all your cars and their attachments, plus a CSV of each kind of record for spreadsheets. Import it here to restore the cars as new ones.</p>
      <a className="button" href={`/api/backup.zip?today=${today()}`}>
        Download backup
      </a>

      <h2>Android app</h2>
      <p>Works without a connection and updates itself. Open this address on your phone, then open the downloaded file to install it.</p>
      <div className="line">
        <code>{app}</code>
        <button onClick={() => run(async () => (await navigator.clipboard.writeText(app), toast({ text: "Address copied" })))}>Copy</button>
      </div>
      <a className="button" href="/android">
        Download the app
      </a>{" "}
      <a className="button" href={`carapp://server?url=${encodeURIComponent(me!.url)}`}>
        Connect this phone
      </a>
      <p>Connect opens the installed app with this server filled in. You can also type {me!.url} there.</p>
      {devices.data?.length === 0 && <p>No phone is signed in.</p>}
      {devices.data?.map((d) => (
        <div key={d.id} className="line">
          <span>
            {d.name}
            <small>
              Version {d.app_version || "unknown"}, last used {new Date(d.last_used_at).toLocaleDateString("en-GB", { dateStyle: "medium" })}
            </small>
          </span>
          <button disabled={run.busy} onClick={() => run(async () => (await api("DELETE", `/devices/${d.id}`), await queries.invalidateQueries({ queryKey: ["devices"] })))}>
            Sign out
          </button>
        </div>
      ))}

      <h2>AI agents</h2>
      <p>Connect an agent such as Claude to this MCP address. It can read your cars and add or change records, but it can't delete any. You can undo all it does in a car's change history.</p>
      <div className="line">
        <code>{mcp}</code>
        <button onClick={() => run(async () => (await navigator.clipboard.writeText(mcp), toast({ text: "Address copied" })))}>Copy</button>
      </div>

      <h2>Account</h2>
      <div className="line">
        <span>
          {me!.user.name}
          <small>Version {me!.version}</small>
        </span>
        <button onClick={() => run(async () => (await api("POST", "/logout"), location.assign("/")))}>Sign out</button>
      </div>
    </main>
  );
}

function Import() {
  const { cars } = useStore();
  const run = useRun();
  const toast = useToast();
  const navigate = useNavigate();
  const input = useRef<HTMLInputElement>(null);
  const [file, setFile] = useState<File | null>(null);
  const [car, setCar] = useState("");
  const [currency, setCurrency] = useState("PLN");
  const [preview, setPreview] = useState<Preview | null>(null);
  const editable = cars.filter((c) => c.role !== "viewer");
  const csv = file?.name.toLowerCase().endsWith(".csv");
  const ready = file && /^[A-Z]{3}$/.test(currency) && (!csv || car);
  const send = (apply: boolean) => {
    const q = new URLSearchParams({ currency, zone: Intl.DateTimeFormat().resolvedOptions().timeZone, ...(csv && { car }), ...(apply && { apply: "1" }) });
    return api<Preview>("POST", "/import?" + q, file!);
  };
  const count = (p: Preview) => Object.entries(p.counts).filter(([k]) => k !== "duplicates");
  return (
    <section id="import">
      <h2>Import</h2>
      <p>Reads Autu Mandu (its .db backup, or the CSV folder as a zip), CarBudget, trip journals as CSV, and backups of this app.</p>
      <div className="line">
        <label className="button">
          {file ? file.name : "Choose a file"}
          <input ref={input} type="file" accept=".zip,.db,.cbg,.csv,.sqlite" onChange={(e) => setFile(e.target.files?.[0] ?? null)} />
        </label>
        {csv ? (
          <select aria-label="Car the trips belong to" value={car} onChange={(e) => setCar(e.target.value)}>
            <option value="">Which car?</option>
            {editable.map((c) => (
              <option key={c.id} value={c.id}>
                {c.data.name}
              </option>
            ))}
          </select>
        ) : (
          file && (
            <label>
              Currency <input className="short" value={currency} maxLength={3} onChange={(e) => setCurrency(e.target.value.toUpperCase())} />
            </label>
          )
        )}
        <button disabled={!ready || run.busy} onClick={() => run(async () => setPreview(await send(false)))}>
          Look inside
        </button>
      </div>
      {preview && (
        <Modal title={`Import from ${preview.format}`} onClose={() => setPreview(null)}>
          <div className="body">
            {preview.cars.length > 0 && <p>New {preview.cars.length === 1 ? "car" : "cars"}: {preview.cars.join(", ")}</p>}
            <ul>
              {count(preview).map(([k, n]) => (
                <li key={k}>
                  {NAMES[k as keyof typeof NAMES]}: {num(n)}
                </li>
              ))}
            </ul>
            {preview.counts.duplicates > 0 && <p>{num(preview.counts.duplicates)} trips are in the journal already.</p>}
            {preview.skipped.length > 0 && (
              <details>
                <summary>{num(preview.skipped.length)} records can't be imported</summary>
                <ul>
                  {preview.skipped.slice(0, 100).map((s, i) => (
                    <li key={i}>{s}</li>
                  ))}
                </ul>
              </details>
            )}
          </div>
          <footer>
            <button onClick={() => setPreview(null)}>Cancel</button>
            <button className="action" disabled={run.busy || count(preview).length === 0}
              onClick={() => run(async () => {
                await send(true);
                await sync();
                setPreview(null);
                setFile(null);
                input.current!.value = "";
                toast({ text: "Imported" });
                navigate("/");
              })}>
              Import
            </button>
          </footer>
        </Modal>
      )}
    </section>
  );
}
