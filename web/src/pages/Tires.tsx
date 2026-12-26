import { useState } from "react";
import { useEdit, useReport } from "../App";
import { newID, sync, type Data, type Mutation, type Rec } from "../api";
import { of, odometer, tireName } from "../fields";
import { date, money, num, parse, today } from "../format";
import { Empty, Modal, useCar, useRun } from "../ui";

const mounted = (r: Rec) => (r.data.mounts ?? []).find((m: Data) => m.off_odometer === undefined);

export function Tires() {
  const { car, canEdit } = useCar();
  const edit = useEdit();
  const { data: report } = useReport();
  const [change, setChange] = useState<{ on?: Rec; off?: Rec } | null>(null);
  const [split, setSplit] = useState<Rec | null>(null);
  const c = car.data;
  const list = of(car, "tires").toSorted((a, b) => Number(!!mounted(b)) - Number(!!mounted(a)) || b.data.bought_date.localeCompare(a.data.bought_date));
  return (
    <main className="page">
      <div className="title">
        <h1>Tyres</h1>
        {canEdit && (
          <button className="action" onClick={() => edit({ kind: "tires" })}>
            Add tyres
          </button>
        )}
      </div>
      {list.length === 0 && <Empty>No tyres yet. Add a set to see how far each one has been driven.</Empty>}
      {list.map((r) => {
        const v = r.data;
        const use = report?.tires.find((t) => t.id === r.id);
        const on = mounted(r);
        return (
          <article key={r.id} className={v.trashed_date ? "card muted" : "card"}>
            <div className="title">
              <h2>{tireName(v)}</h2>
              {canEdit && (
                <div className="buttons">
                  {on ? (
                    <button onClick={() => setChange({ off: r })}>Take off</button>
                  ) : (
                    !v.trashed_date && <button onClick={() => setChange({ on: r })}>Put on</button>
                  )}
                  {v.quantity > 1 && !v.trashed_date && <button onClick={() => setSplit(r)}>Split set</button>}
                  <button className="link" onClick={() => edit({ kind: "tires", record: r })}>
                    Edit
                  </button>
                </div>
              )}
            </div>
            <p>
              <b>{on ? `On the car since ${date(on.date)}` : v.trashed_date ? `Disposed of on ${date(v.trashed_date)}` : "Stored"}</b>
              {use && `, driven ${num(use.distance)} ${c.distance_unit}`}
            </p>
            <p>
              {[`${v.quantity} pieces`, { summer: "summer", winter: "winter", all: "all seasons" }[v.season as string], v.size, v.dot && `DOT ${v.dot}`, `bought ${date(v.bought_date)}`, v.price && money(v.price, c.currency)].filter(Boolean).join(", ")}
            </p>
            {v.mounts?.length > 0 && (
              <ul>
                {v.mounts.map((m: Data, i: number) => (
                  <li key={i}>
                    {date(m.date)} at {num(m.odometer)}
                    {m.off_odometer !== undefined && `, off ${date(m.off_date)} at ${num(m.off_odometer)}`}
                  </li>
                ))}
              </ul>
            )}
          </article>
        );
      })}
      {change && <Change {...change} others={list.filter((r) => mounted(r) && r.id !== change.on?.id)} onClose={() => setChange(null)} />}
      {split && <Split set={split} onClose={() => setSplit(null)} />}
    </main>
  );
}

function Change({ on, off, others, onClose }: { on?: Rec; off?: Rec; others: Rec[]; onClose: () => void }) {
  const { car } = useCar();
  const run = useRun();
  const [day, setDay] = useState(today());
  const [at, setAt] = useState(String(odometer(car)));
  // Everything mounted comes off, unless both sets together still fit the car.
  const count = (l: Rec[]) => l.reduce((n, r) => n + r.data.quantity, 0);
  const [swap, setSwap] = useState(!!on && others.length > 0 && count([...others, on]) > (car.data.num_tires || 4));
  const o = parse(at);
  const wrong = Number.isNaN(o) || !day;
  const save = () =>
    run(async () => {
      const takeOff = (r: Rec): Mutation => ({
        car_id: car.id, record_id: r.id, kind: "tires",
        patch: { mounts: r.data.mounts.map((m: Data) => (m.off_odometer === undefined ? { ...m, off_date: day, off_odometer: o } : m)) },
      });
      const list = off ? [takeOff(off)] : swap ? others.map(takeOff) : [];
      if (on) list.push({ car_id: car.id, record_id: on.id, kind: "tires", patch: { mounts: [...(on.data.mounts ?? []), { date: day, odometer: o }] } });
      await sync(list);
      onClose();
    });
  return (
    <Modal title={`${on ? "Put on" : "Take off"} ${tireName((on ?? off)!.data)}`} onClose={onClose}>
      <div className="body fields">
        <div className="field half">
          <label htmlFor="day">Date</label>
          <input id="day" type="date" value={day} onChange={(e) => setDay(e.target.value)} />
        </div>
        <div className="field half">
          <label htmlFor="at">Odometer, {car.data.distance_unit}</label>
          <input id="at" inputMode="numeric" value={at} onChange={(e) => setAt(e.target.value)} />
        </div>
        {on && others.length > 0 && (
          <label className="check">
            <input type="checkbox" checked={swap} onChange={(e) => setSwap(e.target.checked)} />
            <span>Take off {others.map((r) => tireName(r.data)).join(" and ")}</span>
          </label>
        )}
      </div>
      <footer>
        <button onClick={onClose}>Cancel</button>
        <button className="action" disabled={run.busy || wrong} onClick={save}>
          Save
        </button>
      </footer>
    </Modal>
  );
}

/** Makes two sets with the same past, for example when two worn tyres are replaced. */
function Split({ set, onClose }: { set: Rec; onClose: () => void }) {
  const { car } = useCar();
  const run = useRun();
  const v = set.data;
  const [n, setN] = useState(String(Math.floor(v.quantity / 2)));
  const count = parse(n);
  const ok = Number.isInteger(count) && count > 0 && count < v.quantity;
  return (
    <Modal title="Split set" onClose={onClose}>
      <div className="body">
        <p>The tyres you split off become a set of their own with the same history, so you can take them off or dispose of them alone.</p>
        <div className="field">
          <label htmlFor="n">How many of {v.quantity} to split off</label>
          <input id="n" inputMode="numeric" value={n} onChange={(e) => setN(e.target.value)} />
        </div>
      </div>
      <footer>
        <button onClick={onClose}>Cancel</button>
        <button
          className="action"
          disabled={run.busy || !ok}
          onClick={() =>
            run(async () => {
              const price = v.price ? Math.round((v.price * count) / v.quantity) : undefined;
              await sync([
                { car_id: car.id, record_id: set.id, kind: "tires", patch: { quantity: v.quantity - count, ...(price && { price: v.price - price }) } },
                { car_id: car.id, record_id: newID(), kind: "tires", patch: { ...v, quantity: count, ...(price && { price }) } },
              ]);
              onClose();
            })
          }
        >
          Split
        </button>
      </footer>
    </Modal>
  );
}
