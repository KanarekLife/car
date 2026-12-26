import type { Car, Data, Kind, Rec } from "./api";
import { CATEGORY, date, money, num, volumeUnit } from "./format";
import { tireName } from "./fields";

export type Entry = { rec: Rec; date: string; title: string; detail: string; amount?: number; odometer?: number };

export const LOGGED: Kind[] = ["refueling", "service", "cost", "tires", "odometer", "trip"];

const each: Record<string, string> = { day: "daily", month: "monthly", quarter: "quarterly", year: "yearly" };

export function entry(rec: Rec, car: Car): Entry {
  const v: Data = rec.data;
  const c = car.data;
  const base = { rec, date: v.date ?? v.bought_date, odometer: v.odometer as number | undefined };
  const join = (...parts: (string | false | undefined)[]) => parts.filter(Boolean).join(", ");
  switch (rec.kind) {
    case "refueling": {
      const unit = volumeUnit(c, v.category);
      return {
        ...base,
        title: v.category === "electricity" ? "Charging" : v.category === "additives" ? v.fuel || "Additives" : "Fuel",
        detail: join(`${num(v.volume / 1000, v.volume % 100 ? 2 : 1)} ${unit} at ${num((v.total * 10) / v.volume, 2)}`, v.end_level ? `to ${v.end_level}%` : v.partial ? "not full" : "full tank", v.station),
        amount: v.total,
      };
    }
    case "service":
      return { ...base, title: v.title, detail: join(v.workshop, v.warranty_until && `warranty until ${date(v.warranty_until)}`) || "Service", amount: v.amount };
    case "cost":
      return { ...base, title: v.title, detail: join(CATEGORY[v.category], v.recurrence && (v.every > 1 ? `every ${v.every} ${v.recurrence}s` : each[v.recurrence]), v.end_date && `until ${date(v.end_date)}`), amount: v.amount };
    case "tires":
      return { ...base, title: tireName(v), detail: join("Tyres bought", `${v.quantity} pieces`, v.season), amount: v.price };
    case "trip":
      return { ...base, title: v.route, detail: join("Trip", v.purpose, v.odometer_end === undefined ? "on the way" : `${num(v.odometer_end - v.odometer_start)} ${c.distance_unit}`), odometer: v.odometer_end ?? v.odometer_start };
    default:
      return { ...base, title: "Odometer reading", detail: v.note ?? "" };
  }
}

export function entries(car: Car, kinds: Kind[]): Entry[] {
  return car.records
    .filter((r) => kinds.includes(r.kind))
    .map((r) => entry(r, car))
    .sort((a, b) => b.date.slice(0, 10).localeCompare(a.date.slice(0, 10)) || (b.odometer ?? 0) - (a.odometer ?? 0));
}

export const amount = (e: Entry, car: Car) => (e.amount ? money(e.amount, car.data.currency) : "");
