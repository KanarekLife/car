// The user's cars, kept in memory and exchanged with the server through /api/sync
// (docs/adr/0001).
import { useSyncExternalStore } from "react";

export type Kind = "car" | "refueling" | "cost" | "service" | "tires" | "reminder" | "trip" | "odometer";
export type Data = Record<string, any>;
export type Rec = { id: string; car_id: string; kind: Kind; data: Data; seq: number; deleted?: boolean; updated_at: string };
export type Role = "owner" | "editor" | "viewer";
export type Car = { id: string; role: Role; counter: number; data: Data; records: Rec[] };
export type Prefs = {
  theme?: "light" | "dark";
  default_car?: string;
  consumption?: "" | "l100" | "kml" | "mpg_us" | "mpg_uk";
  odometer_mode?: "total" | "trip";
  snooze_days?: number;
  guess?: boolean;
  reports?: string[];
};
export type Me = { user: { id: string; name: string; prefs: Prefs }; version: string; url: string };

export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
  ) {
    super(message);
  }
}

export async function api<T = any>(method: string, path: string, body?: unknown): Promise<T> {
  const raw = body instanceof Blob;
  let res: Response;
  try {
    res = await fetch("/api" + path, {
      method,
      body: body === undefined ? undefined : raw ? body : JSON.stringify(body),
      headers: body === undefined || raw ? {} : { "Content-Type": "application/json" },
    });
  } catch {
    throw new ApiError(0, "The server can't be reached. Check your connection.");
  }
  if (res.status === 401) {
    location.assign("/login?next=" + encodeURIComponent(location.pathname + location.search));
    return new Promise(() => {});
  }
  const text = await res.text();
  let data: any;
  try {
    data = text ? JSON.parse(text) : undefined;
  } catch {
    data = undefined;
  }
  if (!res.ok) throw new ApiError(res.status, data?.error ?? "The server can't answer right now. Try again.");
  return data;
}

export const newID = () => crypto.randomUUID();

// ---------- store ----------

type State = { me: Me | null; cars: Car[]; loaded: boolean };
let state: State = { me: null, cars: [], loaded: false };
const listeners = new Set<() => void>();

function set(change: Partial<State>) {
  state = { ...state, ...change };
  for (const f of listeners) f();
}

export const useStore = () =>
  useSyncExternalStore(
    (f) => {
      listeners.add(f);
      return () => listeners.delete(f);
    },
    () => state,
  );

export async function start() {
  const me = await api<Me>("GET", "/me");
  set({ me });
  await sync();
}

export async function setPrefs(change: Partial<Prefs>) {
  const me = state.me!;
  const prefs = { ...me.user.prefs, ...change };
  set({ me: { ...me, user: { ...me.user, prefs } } });
  await api("PUT", "/me/prefs", prefs);
}

export type Mutation = { car_id: string; record_id: string; kind: Kind; patch?: Data; delete?: boolean };
type Answer = {
  results: { id: string; error?: string }[];
  cars: { id: string; role: Role; counter: number; reset?: boolean; records: Rec[] }[];
};

let queue: Promise<unknown> = Promise.resolve();

/** Sends changes and fetches everything new. One at a time, so that answers arrive in order. */
export function sync(mutations: Mutation[] = []): Promise<void> {
  const run = queue.then(async () => {
    const answer = await api<Answer>("POST", "/sync", {
      cursors: Object.fromEntries(state.cars.map((c) => [c.id, c.counter])),
      mutations: mutations.map((m) => ({ id: newID(), ...m })),
    });
    set({ cars: merge(state.cars, answer.cars), loaded: true });
    const refused = answer.results.find((r) => r.error);
    if (refused) throw new ApiError(422, refused.error!);
  });
  queue = run.catch(() => {});
  return run;
}

export function merge(old: Car[], incoming: Answer["cars"]): Car[] {
  return incoming.map((c) => {
    const before = c.reset ? undefined : old.find((o) => o.id === c.id);
    if (before && c.records.length === 0) return before.role === c.role ? before : { ...before, role: c.role };
    const records = new Map((before?.records ?? []).map((r) => [r.id, r]));
    for (const r of c.records) {
      if (r.deleted) records.delete(r.id);
      else records.set(r.id, r);
    }
    return { id: c.id, role: c.role, counter: c.counter, data: records.get(c.id)?.data ?? before?.data ?? {}, records: [...records.values()] };
  });
}

/** The fields that differ; a field that is gone becomes null. */
export function diff(from: Data, to: Data): Data {
  const patch: Data = {};
  for (const k of Object.keys(to)) if (JSON.stringify(from[k]) !== JSON.stringify(to[k])) patch[k] = to[k];
  for (const k of Object.keys(from)) if (!(k in to)) patch[k] = null;
  return patch;
}

export async function upload(car: string, file: File): Promise<{ id: string; name: string }> {
  const id = newID();
  await api("PUT", `/cars/${car}/files/${id}?name=${encodeURIComponent(file.name)}`, file);
  return { id, name: file.name.slice(0, 200) };
}

// ---------- reports ----------

export type Point = {
  id: string; date: string; odometer: number; distance: number; volume: number; total: number;
  unit_price: number; consumption: number | null; guessed?: boolean;
};
export type Series = { category: string; points: Point[]; average: number | null; lowest: number | null; highest: number | null; last: number | null };
export type Deadline = {
  id: string; title: string; type: string; due_date?: string; due_odometer?: number; days_left?: number; distance_left?: number;
  expected?: string; state: "overdue" | "soon" | "later" | "snoozed"; repeats: boolean; dismissed?: boolean;
};
export type Totals = {
  from: string; to: string; distance: number; costs: Record<string, number>; gross: number; income: number; net: number;
  running: number; per_distance: number; per_month: number; per_day: number;
};
export type TripSum = { key: string; count: number; distance: number };
export type Report = {
  today: string; odometer: number; distance_per_day: number; deadlines: Deadline[]; consumption: Series[];
  months: { month: string; distance: number; costs: Record<string, number>; total: number }[];
  totals: Totals; year: Totals;
  trips: { count: number; open: number; distance: number; business: number; private: number; commute: number; costs: number; by_purpose: TripSum[]; by_month: TripSum[] };
  tires: { id: string; name: string; season: string; state: "mounted" | "stored" | "trashed"; distance: number; days: number }[];
  insights: {
    unusual: { refueling_id: string; date: string; consumption: number; usual: number; percent: number }[];
    forecast: { distance: number; fuel: number; recurring: number; service: number; total: number };
    value: { paid: number; now: number; estimated: boolean; per_distance: number; true_distance: number } | null;
  };
  problems: { date: string; odometer: number; earlier: number }[];
};
