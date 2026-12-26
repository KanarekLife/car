// The form that adds and edits every kind of record.
import { Fragment, useMemo, useState } from "react";
import { diff, newID, setPrefs, sync, upload, useStore, type Car, type Data, type Kind, type Mutation, type Rec } from "./api";
import { nearestStation, position, type Place } from "./place";
import { completed, fieldsOf, initial, NAMES, newest, of, type Field } from "./fields";
import { consumption, consumptionUnit, num, parse, symbol, volumeName, volumeUnit } from "./format";
import { Modal, Sign, useRun, useToast } from "./ui";

type Draft = Record<string, any>; // texts as typed; lists of drafts

const SCALE: Record<string, number> = { money: 100, volume: 1000 };
const isNumber = (t: string) => ["int", "money", "volume", "decimal", "percent"].includes(t);

export function toDraft(fields: Field[], v: Data): Draft {
  const d: Draft = {};
  for (const f of fields) {
    const x = v[f.key];
    if (f.type === "list") d[f.key] = (x ?? []).map((e: Data) => ({ $id: e.id, ...toDraft(f.fields!, e) }));
    else if (f.type === "files") d[f.key] = x ?? [];
    else if (f.type === "check") d[f.key] = !!x;
    else if (x === undefined || x === null) d[f.key] = "";
    else if (SCALE[f.type]) d[f.key] = String(x / SCALE[f.type]);
    else d[f.key] = String(x);
  }
  return d;
}

/** The record's values, or what is wrong by field. Empty fields are left out. */
export function fromDraft(fields: Field[], d: Draft): { values: Data; errors: Record<string, string> } {
  const values: Data = {};
  const errors: Record<string, string> = {};
  for (const f of fields) {
    if (f.show && !f.show(d)) continue;
    const x = d[f.key];
    if (f.type === "list") {
      const list = (x ?? []).map((e: Draft, i: number) => {
        const r = fromDraft(f.fields!, e);
        for (const [k, m] of Object.entries(r.errors)) errors[`${f.key}.${i}.${k}`] = m;
        return e.$id ? { id: e.$id, ...r.values } : r.values;
      });
      if (list.length) values[f.key] = list;
    } else if (f.type === "files") {
      if (x?.length) values[f.key] = x;
    } else if (f.type === "check") {
      if (x) values[f.key] = true;
    } else if (!String(x ?? "").trim()) {
      if (f.required) errors[f.key] = "Fill this in";
    } else if (isNumber(f.type)) {
      const n = parse(x);
      if (Number.isNaN(n)) errors[f.key] = "This is not a number";
      else values[f.key] = f.type === "decimal" ? n : Math.round(n * (SCALE[f.type] ?? 1));
    } else values[f.key] = f.type === "note" ? x : x.trim();
  }
  return { values, errors };
}

export function FieldInput({ field: f, value, error, onChange, car, id }: { field: Field; value: any; error?: string; onChange: (v: any) => void; car: Car; id: string }) {
  const currency = symbol(car.data.currency ?? "PLN");
  if (f.type === "check")
    return (
      <label className="check">
        <input type="checkbox" checked={!!value} onChange={(e) => onChange(e.target.checked)} />
        <span>
          {f.label}
          {f.hint && <small>{f.hint}</small>}
        </span>
      </label>
    );
  const common = { id, value: value ?? "", "aria-invalid": !!error, "aria-describedby": error || f.hint ? id + "-hint" : undefined };
  // A refueling may have a date without a time.
  const type = { date: "date", moment: String(value).length === 10 ? "date" : "datetime-local", time: "time" }[f.type as string];
  if (f.type === "date") common.value = String(common.value).slice(0, 10);
  return (
    <div className={f.half ? "field half" : "field"}>
      <label htmlFor={id}>{f.type === "money" ? `${f.label}, ${currency}` : f.label}</label>
      {f.type === "select" ? (
        <select {...common} onChange={(e) => onChange(e.target.value)}>
          {f.options!.map(([v, l]) => (
            <option key={v} value={v}>
              {l}
            </option>
          ))}
        </select>
      ) : f.type === "note" ? (
        <textarea {...common} rows={2} onChange={(e) => onChange(e.target.value)} />
      ) : f.type === "color" ? (
        <input id={id} type="color" value={value || "#3c4341"} onChange={(e) => onChange(e.target.value)} />
      ) : (
        <input
          {...common}
          type={type ?? "text"}
          inputMode={f.type === "int" || f.type === "percent" ? "numeric" : isNumber(f.type) ? "decimal" : undefined}
          list={f.suggest?.length ? id + "-list" : undefined}
          autoComplete="off"
          onChange={(e) => onChange(f.key === "currency" ? e.target.value.toUpperCase() : e.target.value)}
        />
      )}
      {!!f.suggest?.length && (
        <datalist id={id + "-list"}>
          {f.suggest.slice(0, 50).map((s) => (
            <option key={s} value={s} />
          ))}
        </datalist>
      )}
      {(error || f.hint) && (
        <small id={id + "-hint"} className={error ? "error" : ""}>
          {error ?? f.hint}
        </small>
      )}
    </div>
  );
}

function ListInput({ field, value, errors, onChange, car }: { field: Field; value: Draft[]; errors: Record<string, string>; onChange: (v: Draft[]) => void; car: Car }) {
  return (
    <fieldset className="list">
      <legend>{field.label}</legend>
      {value.map((e, i) => (
        <div key={i} className="row">
          {field.fields!.map((f) => (
            <FieldInput key={f.key} id={`${field.key}-${i}-${f.key}`} field={f} car={car} value={e[f.key]} error={errors[`${field.key}.${i}.${f.key}`]}
              onChange={(x) => onChange(value.map((o, k) => (k === i ? { ...o, [f.key]: x } : o)))} />
          ))}
          <button type="button" className="icon" aria-label={`Remove ${field.item} ${i + 1}`} onClick={() => onChange(value.filter((_, k) => k !== i))}>
            ✕
          </button>
        </div>
      ))}
      <button type="button" onClick={() => onChange([...value, { ...toDraft(field.fields!, {}), ...(field.key === "tanks" && { $id: newID(), category: "gasoline" }) }])}>
        Add {field.item}
      </button>
    </fieldset>
  );
}

function FilesInput({ field, value, onChange, car, run }: { field: Field; value: { id: string; name: string }[]; onChange: (f: (old: any[]) => any[]) => void; car: Car; run: ReturnType<typeof useRun> }) {
  return (
    <fieldset className="list">
      <legend>{field.label}</legend>
      {value.map((a) => (
        <div key={a.id} className="file">
          <a href={`/api/cars/${car.id}/files/${a.id}`} target="_blank" rel="noreferrer">
            {a.name}
          </a>
          <button type="button" className="icon" aria-label={`Remove ${a.name}`} onClick={() => onChange((l) => l.filter((x) => x.id !== a.id))}>
            ✕
          </button>
        </div>
      ))}
      <label className="button">
        {run.busy ? "Uploading" : "Add files"}
        <input
          type="file"
          multiple
          accept="image/*,application/pdf"
          disabled={run.busy}
          onChange={(e) => {
            const files = [...(e.target.files ?? [])];
            e.target.value = "";
            run(async () => {
              for (const f of files) {
                const a = await upload(car.id, f);
                onChange((l) => [...l, a]);
              }
            });
          }}
        />
      </label>
    </fieldset>
  );
}

const tripType = (v: Data) => {
  const kinds = ["business", "private", "commute"].filter((k) => v[k]);
  return kinds.length === 1 ? kinds[0] : kinds.length ? "mixed" : "private";
};

export type Editing = { kind: Kind; record?: Rec; start?: Data; onSaved?: (id: string) => void };

export function RecordForm({ car, kind, record, start, onSaved, onClose }: Editing & { car: Car; onClose: () => void }) {
  const { me } = useStore();
  const prefs = me!.user.prefs;
  const toast = useToast();
  const run = useRun();
  const uploading = useRun();
  const locating = useRun();
  const [place, setPlace] = useState<Place | null>(record?.data.lat !== undefined ? { lat: record.data.lat, lon: record.data.lon } : null);
  const locate = () =>
    locating(async () => {
      const at = await position();
      setPlace(at);
      const station = nearestStation(car, at);
      if (station) setDraft((d) => ({ ...d, station }));
      else toast({ text: "No known station nearby. Its place is saved with this refueling." });
    });
  const fields = useMemo(() => fieldsOf(kind, car), []); // options stay while the form is open
  const [draft, setDraft] = useState<Draft>(() => {
    const v = record?.data ?? { ...initial(kind, car), ...start };
    const d = toDraft(fields, v);
    if (kind === "refueling" && v.volume) d.$price = num((v.total * 10) / v.volume, 3).replace(/\u00a0/g, "");
    if (kind === "refueling" && !record) d.odometer = "";
    if (kind === "trip") d.$type = tripType(v);
    return d;
  });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [more, setMore] = useState(!!record);
  const [byTrip, setByTrip] = useState(kind === "refueling" && !record && prefs.odometer_mode === "trip");

  const before = useMemo(() => {
    if (kind !== "refueling") return undefined;
    const date = draft.date || "9999";
    return newest(of(car, "refueling").filter((r) => r.id !== record?.id && r.data.date <= date && r.data.category === draft.category))[0]?.data;
  }, [draft.date, draft.category]);
  const typed = parse(String(draft.odometer ?? ""));
  const reading = byTrip ? typed + (before?.odometer ?? 0) : typed;

  const change = (f: Field, x: any) =>
    setDraft((old) => {
      const d = { ...old, [f.key]: x };
      if (kind === "refueling") {
        const [volume, price, total] = [d.volume, d.$price, d.total].map((s) => parse(String(s)));
        const plain = (n: number, digits: number) => (Number.isFinite(n) ? n.toFixed(digits) : "");
        if (f.key === "total" && volume > 0) d.$price = plain(total / volume, 3);
        else if (f.key === "total" && price > 0) d.volume = plain(total / price, 2);
        else if ((f.key === "volume" || f.key === "$price") && volume > 0 && price >= 0) d.total = plain(volume * price, 2);
        else if (f.key === "volume" && volume > 0 && total > 0) d.$price = plain(total / volume, 3);
        else if (f.key === "$price" && price > 0 && total > 0) d.volume = plain(total / price, 2);
      }
      if (kind === "trip" && f.key === "route" && !record) {
        const same = newest(of(car, "trip").filter((r) => r.data.route === x))[0]?.data;
        if (same) {
          d.purpose ||= same.purpose ?? "";
          d.companies ||= same.companies ?? "";
          d.$type = tripType(same);
        }
      }
      return d;
    });

  const save = () => {
    const { values, errors } = fromDraft(fields, draft);
    if (kind === "refueling") {
      delete values.$price;
      if (values.odometer !== undefined) values.odometer = reading;
      if (place) Object.assign(values, place);
      if (values.volume !== undefined && values.volume <= 0) errors.volume = "This must be more than zero";
    }
    if (kind === "trip") {
      const type = values.$type;
      delete values.$type;
      const distance = values.odometer_end - values.odometer_start;
      if (distance < 0) errors.odometer_end = "This is before the start";
      if (type !== "mixed" && distance > 0) values[type] = distance;
      for (const k of ["start_lat", "start_lon", "end_lat", "end_lon"]) if (record?.data[k] !== undefined) values[k] = record.data[k];
    }
    if (kind === "reminder") {
      if (!values.after_count !== !values.after_unit) errors.after_count = "Give both a number and a unit";
      if (!values.after_count && !values.after_distance && !values.due_date) errors.due_date = "Give a date, a time or a distance";
      for (const k of ["snoozed_until", "dismissed", "done_date"]) if (record?.data[k] !== undefined) values[k] = record.data[k];
    }
    setErrors(errors);
    if (Object.keys(errors).length) {
      setMore(true);
      return;
    }
    run(async () => {
      const id = record?.id ?? (kind === "car" ? car.id : newID());
      const list: Mutation[] = [{ car_id: car.id, record_id: id, kind, patch: diff(record?.data ?? {}, values) }];
      const reminder = kind === "service" && values.reminder_id !== record?.data.reminder_id && of(car, "reminder").find((r) => r.id === values.reminder_id);
      if (reminder)
        list.push({ car_id: car.id, record_id: reminder.id, kind: "reminder", patch: diff(reminder.data, completed(reminder.data, values.date, values.odometer ?? reminder.data.start_odometer)) });
      await sync(list);
      onSaved?.(id);
      onClose();
    });
  };

  const remove = () =>
    run(async () => {
      await sync([{ car_id: car.id, record_id: record!.id, kind, delete: true }]);
      onClose();
      toast({ text: `${NAMES[kind]} deleted`, action: { label: "Undo", run: () => sync([{ car_id: car.id, record_id: record!.id, kind, patch: record!.data }]) } });
    });

  const shown = fields.filter((f) => !f.show || f.show(draft));
  const firstMore = shown.findIndex((f) => f.group);
  const volume = parse(String(draft.volume ?? ""));
  const distance = reading - (before?.odometer ?? NaN);
  const c = car.data;
  const measured = kind === "refueling" && draft.category !== "additives" && !draft.partial && !before?.partial && distance > 0 && volume > 0 && draft.category !== "electricity";

  return (
    <Modal title={record ? NAMES[kind] : `Add ${NAMES[kind].toLowerCase()}`} onClose={onClose}>
      <form
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          save();
        }}
      >
        <div className="body fields">
          {shown.map((f, i) => {
            if (firstMore >= 0 && i >= firstMore && !more)
              return i === firstMore ? (
                <button key="more" type="button" onClick={() => setMore(true)}>
                  More details
                </button>
              ) : null;
            if (f.type === "list")
              return <ListInput key={f.key} field={f} car={car} value={draft[f.key]} errors={errors} onChange={(x) => change(f, x)} />;
            if (f.type === "files")
              return <FilesInput key={f.key} field={f} car={car} run={uploading} value={draft[f.key]} onChange={(g) => setDraft((d) => ({ ...d, [f.key]: g(d[f.key]) }))} />;
            const labelled =
              kind !== "refueling" ? f
              : f.key === "volume" ? { ...f, label: volumeName(c, draft.category) }
              : f.key === "$price" ? { ...f, label: `Price per ${volumeUnit(c, draft.category)}, ${symbol(c.currency)}` }
              : f.key !== "odometer" ? f
              : { ...f, label: byTrip ? `Driven since the last one, ${c.distance_unit}` : f.label,
                  hint: !before ? undefined : byTrip ? (reading > 0 ? `Odometer ${num(reading)} ${c.distance_unit}` : `Last one at ${num(before.odometer)}`) : distance > 0 ? `${num(distance)} ${c.distance_unit} since the last one` : `Last one at ${num(before.odometer)} ${c.distance_unit}` };
            return (
              <Fragment key={f.key}>
              <div className={f.half ? "half" : "full"}>
                <FieldInput id={"f-" + f.key} field={labelled} car={car} value={draft[f.key]} error={errors[f.key]} onChange={(x) => change(f, x)} />
                {f.key === "odometer" && kind === "refueling" && before && !record && (
                  <button
                    type="button"
                    className="link"
                    onClick={() => {
                      setByTrip(!byTrip);
                      setDraft((d) => ({ ...d, odometer: "" }));
                      setPrefs({ odometer_mode: byTrip ? "total" : "trip" }).catch(() => {});
                    }}
                  >
                    {byTrip ? "Enter the odometer instead" : "Enter the trip meter instead"}
                  </button>
                )}
                {f.key === "station" && kind === "refueling" && !place && (
                  <button type="button" className="link" disabled={locating.busy} onClick={locate}>
                    Use my location
                  </button>
                )}
              </div>
              {f.key === "partial" && measured && (
                <Sign>
                  <p>
                    <span>This tank</span>
                    <span>
                      {num(consumption((volume / distance) * 100, c, draft.category, prefs), 1)} <small>{consumptionUnit(c, draft.category, prefs)}</small>
                    </span>
                  </p>
                </Sign>
              )}
              </Fragment>
            );
          })}
        </div>
        <footer>
          {record && kind !== "car" && (
            <button type="button" className="danger start" disabled={run.busy} onClick={remove}>
              Delete
            </button>
          )}
          <button type="button" onClick={onClose}>
            Cancel
          </button>
          <button type="submit" className="action" disabled={run.busy || uploading.busy}>
            Save
          </button>
        </footer>
      </form>
    </Modal>
  );
}
