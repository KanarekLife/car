import { Link } from "react-router";
import { AddMenu, useEdit, useReport } from "../App";
import { Bars, Figure, LineChart } from "../charts";
import { amount, entries } from "../entries";
import { odometer } from "../fields";
import { addDays, burned, CATEGORY, consumption, consumptionUnit, date, dayNumber, money, num, symbol, today } from "../format";
import { leftFirst, Post, Sign, useCar } from "../ui";

export function Road() {
  const { car, prefs, canEdit } = useCar();
  const edit = useEdit();
  const { data: r, error } = useReport();
  const c = car.data;
  const unit = c.distance_unit;
  const year = today().slice(0, 4);
  const list = entries(car, ["refueling", "service", "cost", "tires", "odometer", "trip"]);
  const due = r?.deadlines.filter((d) => d.state !== "snoozed").slice(0, 4) ?? [];
  const main = r?.consumption.filter(burned).toSorted((a, b) => b.points.length - a.points.length)[0];
  const since = addDays(today(), -365);
  const measured = main?.points.filter((p) => p.consumption !== null) ?? [];
  const recent = measured.filter((p) => p.date >= since);
  const shown = recent.length > 2 ? recent : measured.slice(-12);
  const costs = r ? Object.entries(r.year.costs).filter(([k, v]) => k !== "income" && v > 0).toSorted((a, b) => b[1] - a[1]) : [];
  const unusual = r?.insights.unusual.filter((u) => u.date >= addDays(today(), -60)).at(-1);
  return (
    <div className="split">
      <div className="road">
        {due.length > 0 && (
          <Link to="deadlines" className="plain" aria-label="Deadlines">
            <Sign>
              {due.map((d) => {
                const l = leftFirst(d, unit);
                return (
                  <p key={d.id} className={d.state === "overdue" ? "over" : ""}>
                    <span aria-hidden>{d.state === "overdue" ? "!" : "↑"}</span>
                    <span>{d.title}</span>
                    <span>
                      {l?.n} <small>{l?.unit}</small>
                    </span>
                  </p>
                );
              })}
            </Sign>
          </Link>
        )}
        {r && due.length === 0 && canEdit && (
          <button type="button" onClick={() => edit({ kind: "reminder" })}>
            Add the first deadline
          </button>
        )}
        <p className="now">
          <strong>{num(odometer(car))}</strong> {unit} today
        </p>
        {list.slice(0, 12).map((e) => (
          <Post key={e.rec.id} title={e.title} detail={[date(e.date), e.detail].filter(Boolean).join(", ")} amount={amount(e, car)} side={e.odometer !== undefined && num(e.odometer)}
            onClick={canEdit ? () => edit({ kind: e.rec.kind, record: e.rec }) : undefined} />
        ))}
        {list.length > 12 && (
          <Link to="log" className="button">
            All {num(list.length)} entries
          </Link>
        )}
      </div>
      <main>
        <div className="title">
          <h1>{c.name}</h1>
          {canEdit && (
            <div className="buttons">
              <button className="action" onClick={() => edit({ kind: "refueling" })}>
                Add refueling
              </button>
              <AddMenu />
            </div>
          )}
        </div>
        {error && <p className="error">The reports can't be loaded: {error.message}</p>}
        {r && r.year.distance > 0 && (
          <p className="lead">
            {num(r.year.distance)} {unit} this year at {num(r.year.per_distance / 100, 2)} {symbol(c.currency)} per {unit}
          </p>
        )}
        {c.sold_date && <p className="lead">Sold on {date(c.sold_date)}</p>}
        {unusual && (
          <p className="note">
            The refueling on {date(unusual.date)} used {Math.abs(unusual.percent)}% {unusual.percent > 0 ? "more" : "less"} than usual.
          </p>
        )}
        {r && r.problems.length > 0 && (
          <p className="note">
            {r.problems.length === 1 ? "An odometer reading is" : `${r.problems.length} odometer readings are`} lower than an earlier one. <Link to="reports#odometer">See which</Link>
          </p>
        )}
        {main && shown.length > 1 && (
          <Figure
            title={`${main.category === "electricity" ? "Energy" : "Fuel"} consumption, ${consumptionUnit(c, main.category, prefs)}`}
            table={{ head: ["Date", "Odometer", "Consumption"], rows: shown.toReversed().map((p) => [date(p.date), num(p.odometer), num(consumption(p.consumption!, c, main.category, prefs), 1)]) }}
          >
            <LineChart
              points={shown.map((p) => ({ x: dayNumber(p.date), y: consumption(p.consumption!, c, main.category, prefs),
                tip: <><b>{num(consumption(p.consumption!, c, main.category, prefs), 1)}</b> {date(p.date)}</> }))}
              xLabel={(x) => new Date(x * 86_400_000).toLocaleDateString("en-GB", { month: "short", year: "2-digit", timeZone: "UTC" })}
            />
          </Figure>
        )}
        {r && costs.length > 0 && (
          <>
            <h2>
              Costs in {year}: {money(r.year.gross, c.currency, 0)}
            </h2>
            <Bars rows={costs.map(([k, v]) => ({ key: k, label: CATEGORY[k], value: v, text: money(v, c.currency, 0) }))} />
          </>
        )}
        {r && r.insights.forecast.total > 0 && (
          <p className="lead">
            Expect about {money(r.insights.forecast.total, c.currency, 0)} over the next 12 months. <Link to="reports#forecast">See the forecast</Link>
          </p>
        )}
        {list.length === 0 && <p className="lead">Add a refueling at your next stop. Consumption shows after the second full tank.</p>}
        <p>
          <Link to="calculator">Trip cost calculator</Link>
        </p>
      </main>
    </div>
  );
}
