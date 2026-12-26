import { useState } from "react";
import { useEdit } from "../App";
import { Bars, DataTable } from "../charts";
import { of } from "../fields";
import { date, money, month, num } from "../format";
import { Empty, Post, useCar } from "../ui";

export function Trips() {
  const { car, canEdit } = useCar();
  const edit = useEdit();
  const [period, setPeriod] = useState("");
  const c = car.data;
  const unit = c.distance_unit;
  const all = of(car, "trip").toSorted((a, b) => b.data.date.localeCompare(a.data.date) || b.data.odometer_start - a.data.odometer_start);
  const open = all.filter((r) => r.data.odometer_end === undefined);
  const list = all.filter((r) => r.data.odometer_end !== undefined && r.data.date.startsWith(period));
  const sum = (f: (v: any) => number | undefined) => list.reduce((n, r) => n + (f(r.data) ?? 0), 0);
  const total = sum((v) => v.odometer_end - v.odometer_start);
  const costs = sum((v) => (v.fuel_cost ?? 0) + (v.other_cost ?? 0));
  const purposes = Map.groupBy(list, (r) => r.data.purpose || "No purpose given");
  const years = [...new Set(all.map((r) => r.data.date.slice(0, 4)))];
  const months = [...new Set(all.map((r) => r.data.date.slice(0, 7)))];
  return (
    <main className="page">
      <div className="title">
        <h1>Trips</h1>
        <div className="buttons">
          {canEdit && (
            <button className="action" onClick={() => edit({ kind: "trip" })}>
              Add trip
            </button>
          )}
        </div>
      </div>
      {open.map((r) => (
        <Post key={r.id} title={`On the way: ${r.data.route}`} detail={`Since ${date(r.data.date)}${r.data.time_start ? ", " + r.data.time_start : ""}, from ${num(r.data.odometer_start)} ${unit}`}
          amount={canEdit && "Finish"} onClick={canEdit ? () => edit({ kind: "trip", record: r }) : undefined} />
      ))}
      {all.length === 0 ? (
        <Empty>No trips yet. The journal keeps business and private distance apart.</Empty>
      ) : (
        <>
          <div className="filters">
            <select aria-label="Period" value={period} onChange={(e) => setPeriod(e.target.value)}>
              <option value="">All trips</option>
              {years.map((y) => (
                <option key={y}>{y}</option>
              ))}
              {months.map((m) => (
                <option key={m} value={m}>
                  {month(m)}
                </option>
              ))}
            </select>
            <span>
              {num(list.length)} trips, {num(total)} {unit}
              {costs > 0 && `, ${money(costs, c.currency)}`}
            </span>
          </div>
          <Bars rows={[["Business", "business"], ["Private", "private"], ["Commute", "commute"]].map(([l, k]) => ({ key: k, label: l, value: sum((v) => v[k]), text: `${num(sum((v) => v[k]))} ${unit}` }))} />
          <DataTable
            head={["Date", "Route", "Purpose", "Odometer", unit, ...(canEdit ? [" "] : [])]}
            rows={list.map((r) => {
              const v = r.data;
              return [
                [date(v.date), v.time_start && `${v.time_start}${v.time_end ? " to " + v.time_end : ""}`].filter(Boolean).join(", "),
                v.route,
                v.purpose,
                `${num(v.odometer_start)} to ${num(v.odometer_end)}`,
                num(v.odometer_end - v.odometer_start),
                ...(canEdit ? [<button key="e" className="link" aria-label={`Edit ${v.route}`} onClick={() => edit({ kind: "trip", record: r })}>Edit</button>] : []),
              ];
            })}
          />
          <h2>By purpose</h2>
          <DataTable head={["Purpose", "Trips", unit]}
            rows={[...purposes].map(([k, l]) => ({ k, n: l.length, d: l.reduce((n, r) => n + r.data.odometer_end - r.data.odometer_start, 0) })).sort((a, b) => b.d - a.d).map((x) => [x.k, num(x.n), num(x.d)])} />
        </>
      )}
    </main>
  );
}
