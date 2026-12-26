import { useState } from "react";
import { useEdit, useReport } from "../App";
import { diff, sync, type Data, type Rec } from "../api";
import { completed, of, odometer } from "../fields";
import { addDays, date, num, parse, today } from "../format";
import { Empty, left, Modal, useCar, useRun } from "../ui";

export function Deadlines() {
  const { car, prefs, canEdit } = useCar();
  const edit = useEdit();
  const run = useRun();
  const { data: report } = useReport();
  const [finishing, setFinishing] = useState<Rec | null>(null);
  const unit = car.data.distance_unit;
  const reminders = of(car, "reminder");
  const over = reminders.filter((r) => r.data.done_date).toSorted((a, b) => b.data.done_date.localeCompare(a.data.done_date));
  const patch = (r: Rec, change: Data) => run(() => sync([{ car_id: car.id, record_id: r.id, kind: "reminder", patch: change }]));
  const days = prefs.snooze_days || 7;
  return (
    <main className="page">
      <div className="title">
        <h1>Deadlines</h1>
        {canEdit && (
          <button className="action" onClick={() => edit({ kind: "reminder" })}>
            Add deadline
          </button>
        )}
      </div>
      {report?.deadlines.length === 0 && <Empty>Nothing is due. Add inspection, insurance or the next oil change, and the Android app reminds you.</Empty>}
      {report?.deadlines.map((d) => {
        const r = reminders.find((x) => x.id === d.id);
        if (!r) return null;
        const v = r.data;
        return (
          <article key={d.id} className="card">
            <div className="title">
              <h2>{d.title}</h2>
              <strong className={d.state === "overdue" ? "error" : ""}>
                {left(d, unit).map((l) => `${l.n} ${l.unit}${l.unit.endsWith("late") ? "" : " left"}`).join(", ")}
              </strong>
            </div>
            <p>
              {d.state === "overdue" ? "Overdue. " : ""}
              Due {[d.due_date && date(d.due_date), d.due_odometer !== undefined && `at ${num(d.due_odometer)} ${unit}`].filter(Boolean).join(" or ")}
              {d.expected && d.expected !== d.due_date && (d.distance_left ?? 0) > 0 && `, around ${date(d.expected)} at your usual distance`}
              {d.state === "snoozed" && `. Snoozed until ${date(v.snoozed_until)}`}
              {d.dismissed && ". No more reminders"}
            </p>
            {v.note && <p className="pre">{v.note}</p>}
            {canEdit && (
              <div className="buttons">
                <button onClick={() => setFinishing(r)}>Done</button>
                {d.type === "service" && <button onClick={() => edit({ kind: "service", start: { title: v.title, reminder_id: r.id } })}>Done, add service</button>}
                {d.state === "snoozed" ? (
                  <button onClick={() => patch(r, { snoozed_until: null })}>Stop snoozing</button>
                ) : (
                  <button onClick={() => patch(r, { snoozed_until: addDays(today(), days) })}>
                    Snooze {days} {days === 1 ? "day" : "days"}
                  </button>
                )}
                <button onClick={() => patch(r, { dismissed: v.dismissed ? null : true })}>{v.dismissed ? "Remind again" : "Stop reminding"}</button>
                <button className="link" onClick={() => edit({ kind: "reminder", record: r })}>
                  Edit
                </button>
              </div>
            )}
          </article>
        );
      })}
      {over.length > 0 && (
        <>
          <h2>Finished</h2>
          {over.map((r) => (
            <p key={r.id}>
              {r.data.title}, {date(r.data.done_date)}{" "}
              {canEdit && (
                <button className="link" onClick={() => patch(r, { done_date: null })}>
                  Bring back
                </button>
              )}
            </p>
          ))}
        </>
      )}
      {finishing && <Finish r={finishing} onClose={() => setFinishing(null)} />}
    </main>
  );
}

function Finish({ r, onClose }: { r: Rec; onClose: () => void }) {
  const { car } = useCar();
  const run = useRun();
  const [day, setDay] = useState(today());
  const [at, setAt] = useState(String(odometer(car)));
  const repeats = r.data.after_count || r.data.after_distance;
  const o = parse(at);
  return (
    <Modal title={r.data.title} onClose={onClose}>
      <div className="body fields">
        <p className="full">{repeats ? "The next one is counted from here." : "This deadline ends."}</p>
        <div className="field half">
          <label htmlFor="day">Done on</label>
          <input id="day" type="date" value={day} onChange={(e) => setDay(e.target.value)} />
        </div>
        {repeats && (
          <div className="field half">
            <label htmlFor="at">Odometer, {car.data.distance_unit}</label>
            <input id="at" inputMode="numeric" value={at} onChange={(e) => setAt(e.target.value)} />
          </div>
        )}
      </div>
      <footer>
        <button onClick={onClose}>Cancel</button>
        <button className="action" disabled={run.busy || !day || Number.isNaN(o)}
          onClick={() => run(async () => {
            await sync([{ car_id: car.id, record_id: r.id, kind: "reminder", patch: diff(r.data, completed(r.data, day, Math.round(o))) }]);
            onClose();
          })}>
          Done
        </button>
      </footer>
    </Modal>
  );
}
