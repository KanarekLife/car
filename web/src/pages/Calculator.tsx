import { useState } from "react";
import { useReport } from "../App";
import type { Report } from "../api";
import { burned, CATEGORY, money, num, parse, symbol, volumeUnit } from "../format";
import { Sign, useCar } from "../ui";

export function Calculator() {
  const { data } = useReport();
  return (
    <main className="narrow">
      <h1>Trip cost calculator</h1>
      {data && <Form r={data} />}
    </main>
  );
}

function Form({ r }: { r: Report }) {
  const { car } = useCar();
  const c = car.data;
  const series = r.consumption.filter(burned);
  const [category, setCategory] = useState(series.toSorted((a, b) => b.points.length - a.points.length)[0]?.category ?? "gasoline");
  const s = series.find((x) => x.category === category);
  const start = (x = s) => ({ used: x?.average ? String(x.average) : "", price: x?.points.length ? String(x.points.at(-1)!.unit_price) : "" });
  const [v, setV] = useState({ distance: "", people: "1", ...start() });
  const [distance, used, price, people] = [v.distance, v.used, v.price, v.people].map(parse);
  const volume = (distance * used) / 100;
  const cost = volume * price;
  const unit = volumeUnit(c, category);
  const input = (key: keyof typeof v, label: string) => (
    <div className="field half">
      <label htmlFor={key}>{label}</label>
      <input id={key} inputMode="decimal" value={v[key]} onChange={(e) => setV({ ...v, [key]: e.target.value })} />
    </div>
  );
  return (
    <>
      <div className="fields">
        {input("distance", `Distance, ${c.distance_unit}`)}
        {series.length > 1 && (
          <div className="field half">
            <label htmlFor="category">Energy</label>
            <select
              id="category"
              value={category}
              onChange={(e) => {
                setCategory(e.target.value);
                setV({ ...v, ...start(series.find((x) => x.category === e.target.value)) });
              }}
            >
              {series.map((x) => (
                <option key={x.category} value={x.category}>
                  {CATEGORY[x.category]}
                </option>
              ))}
            </select>
          </div>
        )}
        {input("used", `Consumption, ${unit}/100 ${c.distance_unit}`)}
        {input("price", `Price per ${unit}, ${symbol(c.currency)}`)}
        {input("people", "People sharing the cost")}
      </div>
      {volume > 0 && (
        <Sign>
          <p>
            <span>Needs</span>
            <span>
              {num(volume, 1)} <small>{unit}</small>
            </span>
          </p>
          {cost >= 0 && (
            <p>
              <span>Costs</span>
              <span>{money(cost * 100, c.currency)}</span>
            </p>
          )}
          {cost >= 0 && people > 1 && (
            <p>
              <span>Each pays</span>
              <span>{money((cost * 100) / people, c.currency)}</span>
            </p>
          )}
        </Sign>
      )}
      <p className="lead">Filled in with your average consumption and the last price you paid.</p>
    </>
  );
}
