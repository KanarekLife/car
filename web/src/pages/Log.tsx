import { useState } from "react";
import { AddMenu, useEdit } from "../App";
import type { Kind } from "../api";
import { amount, entries, LOGGED } from "../entries";
import { date, money, num } from "../format";
import { Empty, useCar } from "../ui";

const LABEL: Record<string, string> = { refueling: "Refuelings", service: "Service", cost: "Costs", tires: "Tyres", odometer: "Odometer readings", trip: "Trips" };

export function Log() {
  const { car, canEdit } = useCar();
  const edit = useEdit();
  const [kind, setKind] = useState("");
  const [year, setYear] = useState("");
  const [text, setText] = useState("");
  const [limit, setLimit] = useState(100);
  const all = entries(car, LOGGED);
  const years = [...new Set(all.map((e) => e.date.slice(0, 4)))];
  const words = text.toLowerCase().split(/\s+/).filter(Boolean);
  const list = all.filter((e) => {
    if (kind && e.rec.kind !== kind) return false;
    if (year && !e.date.startsWith(year)) return false;
    const hay = `${e.date} ${e.title} ${e.detail} ${e.rec.data.note ?? ""} ${e.rec.data.fuel ?? ""}`.toLowerCase();
    return words.every((w) => hay.includes(w));
  });
  const sum = list.reduce((n, e) => n + (e.amount ?? 0), 0);
  return (
    <main className="page">
      <div className="title">
        <h1>Log</h1>
        {canEdit && (
          <div className="buttons">
            <button className="action" onClick={() => edit({ kind: "refueling" })}>
              Add refueling
            </button>
            <AddMenu />
          </div>
        )}
      </div>
      <div className="filters">
        <input type="search" aria-label="Search" placeholder="Search" value={text} onChange={(e) => setText(e.target.value)} />
        <select aria-label="Kind" value={kind} onChange={(e) => setKind(e.target.value as Kind)}>
          <option value="">Everything</option>
          {LOGGED.map((k) => (
            <option key={k} value={k}>
              {LABEL[k]}
            </option>
          ))}
        </select>
        <select aria-label="Year" value={year} onChange={(e) => setYear(e.target.value)}>
          <option value="">All years</option>
          {years.map((y) => (
            <option key={y}>{y}</option>
          ))}
        </select>
        <span>
          {num(list.length)} entries{sum !== 0 && `, ${money(sum, car.data.currency)}`}
        </span>
      </div>
      {list.length === 0 ? (
        <Empty>{all.length ? "Nothing matches." : "Nothing here yet."}</Empty>
      ) : (
        <div className="scroll">
          <table className="log">
            <thead>
              <tr>
                <th>Date</th>
                <th>Entry</th>
                <th>Details</th>
                <th>{car.data.distance_unit}</th>
                <th>Amount</th>
              </tr>
            </thead>
            <tbody>
              {list.slice(0, limit).map((e) => (
                <tr key={e.rec.id}>
                  <td>{date(e.date)}</td>
                  <td>
                    {canEdit ? (
                      <button type="button" className="link" onClick={() => edit({ kind: e.rec.kind, record: e.rec })}>
                        {e.title}
                      </button>
                    ) : (
                      e.title
                    )}
                  </td>
                  <td>{e.detail}</td>
                  <td>{e.odometer !== undefined && num(e.odometer)}</td>
                  <td>{amount(e, car)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {list.length > limit && <button onClick={() => setLimit(limit + 200)}>Show more</button>}
    </main>
  );
}
