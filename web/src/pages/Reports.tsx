import { useEffect, useState, type ReactNode } from "react";
import { useReport } from "../App";
import { setPrefs, type Report, type Totals } from "../api";
import { Bars, ColumnChart, DataTable, Figure, LineChart } from "../charts";
import { of } from "../fields";
import { burned, CATEGORY, consumption, consumptionUnit, date, dayNumber, money, month, num, symbol, volumeUnit } from "../format";
import { Empty, useCar, useRun } from "../ui";

const ORDER = ["totals", "consumption", "costs", "categories", "price", "distance", "odometer", "forecast", "value"];
const TITLES: Record<string, string> = {
  totals: "Totals", consumption: "Consumption", costs: "Costs by month", categories: "Costs by category", price: "Fuel prices",
  distance: "Distance by month", odometer: "Odometer", forecast: "Forecast", value: "What the car really costs",
};
const xDate = (x: number) => new Date(x * 86_400_000).toLocaleDateString("en-GB", { month: "short", year: "2-digit", timeZone: "UTC" });

export function Reports() {
  const { prefs } = useCar();
  const { data: r, error } = useReport();
  const run = useRun();
  const [arranging, setArranging] = useState(false);
  const saved = (prefs.reports ?? []).filter((k) => ORDER.includes(k));
  const order = [...saved, ...ORDER.filter((k) => !saved.includes(k))];
  const [years, setYears] = useState(1);
  useEffect(() => {
    if (r && location.hash) document.getElementById(location.hash.slice(1))?.scrollIntoView();
  }, [!r]);
  const move = (i: number, by: number) => {
    const next = [...order];
    [next[i], next[i + by]] = [next[i + by], next[i]];
    run(() => setPrefs({ reports: next }));
  };
  return (
    <main className="page">
      <div className="title">
        <h1>Reports</h1>
        <div className="buttons">
          <select aria-label="Period" value={years} onChange={(e) => setYears(Number(e.target.value))}>
            <option value={1}>Last 12 months</option>
            <option value={3}>Last 3 years</option>
            <option value={0}>Everything</option>
          </select>
          <button aria-pressed={arranging} onClick={() => setArranging(!arranging)}>
            {arranging ? "Done" : "Arrange"}
          </button>
        </div>
      </div>
      {error && <p className="error">The reports can't be loaded: {error.message}</p>}
      {arranging ? (
        <ol className="arrange">
          {order.map((k, i) => (
            <li key={k}>
              <span>{TITLES[k]}</span>
              <button disabled={i === 0} aria-label={`Move ${TITLES[k]} up`} onClick={() => move(i, -1)}>
                ↑
              </button>
              <button disabled={i === order.length - 1} aria-label={`Move ${TITLES[k]} down`} onClick={() => move(i, 1)}>
                ↓
              </button>
            </li>
          ))}
        </ol>
      ) : (
        r && order.map((k) => <Section key={k} id={k} r={r} years={years} />)
      )}
    </main>
  );
}

function Section({ id, r, years }: { id: string; r: Report; years: number }) {
  const body = useSection(id, r, years);
  return body && <section id={id}>{body}</section>;
}

function useSection(id: string, r: Report, years: number): ReactNode {
  const { car, prefs } = useCar();
  const c = car.data;
  const unit = c.distance_unit;
  const cash = (n: number, digits = 0) => money(n, c.currency, digits);
  const months = years ? r.months.slice(-12 * years) : r.months;
  const from = years ? months[0].month : "";
  const monthBars = (value: (m: (typeof months)[0]) => number, tip: (m: (typeof months)[0]) => ReactNode) =>
    months.map((m) => ({ key: m.month, short: month(m.month).slice(0, 3) + (months.length > 12 ? " " + m.month.slice(2, 4) : ""), value: value(m), tip: tip(m) }));
  switch (id) {
    case "totals": {
      const rows: [string, (t: Totals) => string][] = [
        ["Distance", (t) => `${num(t.distance)} ${unit}`],
        ["Spent", (t) => cash(t.gross)],
        ["Income", (t) => cash(t.income)],
        ["Spent less income", (t) => cash(t.net)],
        ["Running costs", (t) => cash(t.running)],
        [`Running costs per ${unit}`, (t) => `${num(t.per_distance / 100, 2)} ${symbol(c.currency)}`],
        ["Running costs per month", (t) => cash(t.per_month)],
        ["Running costs per day", (t) => cash(t.per_day, 2)],
      ];
      return (
        <>
          <h2>Totals</h2>
          <DataTable head={["", "This year", `Since ${date(r.totals.from)}`]} rows={rows.map(([n, f]) => [n, f(r.year), f(r.totals)])} />
          <p className="lead">Running costs leave out the purchase price.</p>
        </>
      );
    }
    case "consumption":
      return r.consumption.filter(burned).map((s) => {
        const points = s.points.filter((p) => p.consumption !== null && p.date >= from);
        if (s.average === null || points.length === 0) return null;
        const f = (n: number) => num(consumption(n, c, s.category, prefs), 1);
        const u = consumptionUnit(c, s.category, prefs);
        const guessed = s.points.filter((p) => p.guessed).length;
        return (
          <Figure key={s.category} title={`${CATEGORY[s.category]} consumption, ${u}`}
            note={`Average ${f(s.average)}, from ${f(s.lowest!)} to ${f(s.highest!)}, last ${f(s.last!)}.${guessed ? ` ${guessed} missing refuelings are estimated.` : ""}`}
            table={{ head: ["Date", "Odometer", "Volume", "Consumption"], rows: points.toReversed().map((p) => [date(p.date), num(p.odometer), num(p.volume / 1000, 2), f(p.consumption!)]) }}>
            {points.length > 1 && (
              <LineChart xLabel={xDate} points={points.map((p) => ({ x: dayNumber(p.date), y: consumption(p.consumption!, c, s.category, prefs), tip: <><b>{f(p.consumption!)} {u}</b> {date(p.date)}, {num(p.odometer)} {unit}</> }))} />
            )}
          </Figure>
        );
      });
    case "price":
      return r.consumption.map((s) => {
        const points = s.points.filter((p) => !p.guessed && p.total > 0 && p.date >= from);
        if (points.length < 2) return null;
        return (
          <Figure key={s.category} title={`${CATEGORY[s.category]} price, ${symbol(c.currency)} per ${volumeUnit(c, s.category)}`}
            table={{ head: ["Date", "Price"], rows: points.toReversed().map((p) => [date(p.date), num(p.unit_price, 2)]) }}>
            <LineChart xLabel={xDate} label={(v) => num(v, 2)} points={points.map((p) => ({ x: dayNumber(p.date), y: p.unit_price, tip: <><b>{num(p.unit_price, 2)}</b> {date(p.date)}</> }))} />
          </Figure>
        );
      });
    case "costs": {
      const list = (m: (typeof months)[0]) => Object.entries(m.costs).filter(([, v]) => v !== 0).toSorted((a, b) => b[1] - a[1]);
      if (!months.some((m) => m.total)) return null;
      return (
        <Figure title={`Costs by month, ${symbol(c.currency)}`} note="The purchase price is left out unless it is spread over months."
          table={{ head: ["Month", "Total", "Made up of"], rows: months.toReversed().map((m) => [month(m.month), cash(m.total), list(m).map(([k, v]) => `${CATEGORY[k]} ${cash(v)}`).join(", ")]) }}>
          <ColumnChart label={(v) => num(v)}
            bars={monthBars((m) => (m.total - (c.amortization_months ? 0 : (m.costs.purchase ?? 0))) / 100, (m) => (
              <>
                <b>{month(m.month)}</b>
                {list(m).map(([k, v]) => (
                  <span key={k}>
                    {CATEGORY[k]} {cash(v)}
                  </span>
                ))}
              </>
            ))} />
        </Figure>
      );
    }
    case "categories": {
      const sums: Record<string, number> = {};
      for (const m of months) for (const [k, v] of Object.entries(m.costs)) sums[k] = (sums[k] ?? 0) + v;
      const rows = Object.entries(sums).filter(([k, v]) => k !== "income" && v > 0).toSorted((a, b) => b[1] - a[1]);
      if (!rows.length) return null;
      const all = rows.reduce((n, [, v]) => n + v, 0);
      return (
        <>
          <h2>Costs by category: {cash(all)}</h2>
          <Bars rows={rows.map(([k, v]) => ({ key: k, label: CATEGORY[k], value: v, text: cash(v) }))} />
          {sums.income < 0 && <p className="lead">Income in this period: {cash(-sums.income)}</p>}
        </>
      );
    }
    case "distance":
      if (!months.some((m) => m.distance)) return null;
      return (
        <Figure title={`Distance by month, ${unit}`} note={`About ${num(r.distance_per_day, 0)} ${unit} a day over the last year.`}
          table={{ head: ["Month", "Distance"], rows: months.toReversed().map((m) => [month(m.month), num(m.distance)]) }}>
          <ColumnChart label={(v) => num(v)} bars={monthBars((m) => m.distance, (m) => <><b>{num(m.distance)} {unit}</b> {month(m.month)}</>)} />
        </Figure>
      );
    case "odometer": {
      const points = of(car, "refueling").concat(of(car, "service"), of(car, "cost"), of(car, "odometer"))
        .filter((x) => x.data.odometer !== undefined && x.data.date >= from)
        .map((x) => ({ date: x.data.date as string, o: x.data.odometer as number }))
        .sort((a, b) => a.date.localeCompare(b.date) || a.o - b.o);
      return (
        <>
          {points.length > 1 && (
            <Figure title={`Odometer, ${unit}`} table={{ head: ["Date", "Odometer"], rows: points.toReversed().map((p) => [date(p.date), num(p.o)]) }}>
              <LineChart xLabel={xDate} label={(v) => num(v)} points={points.map((p) => ({ x: dayNumber(p.date), y: p.o, tip: <><b>{num(p.o)} {unit}</b> {date(p.date)}</> }))} />
            </Figure>
          )}
          {r.problems.length > 0 && (
            <>
              <h2>Readings that don't fit</h2>
              <DataTable head={["Date", "Reading", "Reached before"]} rows={r.problems.map((p) => [date(p.date), num(p.odometer), num(p.earlier)])} />
            </>
          )}
        </>
      );
    }
    case "forecast": {
      const f = r.insights.forecast;
      if (!f.total) return null;
      return (
        <>
          <h2>Next 12 months: about {cash(f.total)}</h2>
          <Bars rows={[["Fuel", f.fuel], ["Known payments", f.recurring], ["Service and tyres", f.service]].map(([k, v]) => ({ key: String(k), label: k, value: Number(v), text: cash(Number(v)) }))} />
          <p className="lead">
            For {num(f.distance)} {unit} at last year's fuel cost, your repeating costs, and the last two years of service.
          </p>
        </>
      );
    }
    case "value": {
      const v = r.insights.value;
      if (!v) return <><h2>What the car really costs</h2><Empty>Enter the date and price you bought the car for, to see its loss in value.</Empty></>;
      return (
        <>
          <h2>What the car really costs</h2>
          <DataTable head={["", ""]} rows={[
            ["Price paid", cash(v.paid)],
            [v.estimated ? "Worth now, estimated at 15% loss a year" : c.sold_date ? "Sold for" : "Worth now", cash(v.now)],
            [`Loss in value per ${unit}`, `${num(v.per_distance / 100, 2)} ${symbol(c.currency)}`],
            [`Everything per ${unit}`, `${num(v.true_distance / 100, 2)} ${symbol(c.currency)}`],
          ]} />
        </>
      );
    }
  }
}
