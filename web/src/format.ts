import type { Data, Prefs, Series } from "./api";

const NBSP = "\u00a0";

/** 148214 as 148 214. */
export function num(n: number, digits = 0): string {
  const [int, frac] = Math.abs(n).toFixed(digits).split(".");
  const s = int.replace(/\B(?=(\d{3})+$)/g, NBSP) + (frac ? "." + frac : "");
  return n < 0 && Number(n.toFixed(digits)) !== 0 ? "\u2212" + s : s;
}

export function symbol(currency: string): string {
  try {
    const parts = new Intl.NumberFormat("en", { style: "currency", currency, currencyDisplay: "narrowSymbol" }).formatToParts(0);
    return parts.find((p) => p.type === "currency")!.value;
  } catch {
    return currency;
  }
}

export const money = (minor: number, currency: string, digits = 2) => num(minor / 100, digits) + NBSP + symbol(currency);

/** Reads what people type: "1 234,56" and "1234.56" alike. NaN when it is no number. */
export function parse(s: string): number {
  const t = s.replace(/[\s\u00a0]/g, "").replace(",", ".");
  return /^-?(\d+\.?\d*|\.\d+)$/.test(t) ? Number(t) : NaN;
}

const pad = (n: number) => String(n).padStart(2, "0");
export const today = (d = new Date()) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
export const now = (d = new Date()) => `${today(d)}T${pad(d.getHours())}:${pad(d.getMinutes())}`;

const utc = (s: string) => new Date(s.slice(0, 10) + "T00:00:00Z");
export const dayNumber = (s: string) => utc(s).getTime() / 86_400_000;
export function addDays(s: string, n: number): string {
  return new Date(utc(s).getTime() + n * 86_400_000).toISOString().slice(0, 10);
}
export const date = (s: string) => utc(s).toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric", timeZone: "UTC" }).replace("Sept", "Sep");
export const month = (s: string) => utc(s + "-01").toLocaleDateString("en-GB", { month: "short", year: "numeric", timeZone: "UTC" }).replace("Sept", "Sep");

// ---------- units ----------

export const volumeUnit = (car: Data, category = "") => (category === "electricity" ? "kWh" : car.volume_unit === "l" ? "l" : "gal");
export const volumeName = (car: Data, category = "") => (category === "electricity" ? "kWh" : car.volume_unit === "l" ? "Litres" : "Gallons");

const KM = 1.609344;
const LITRES: Record<string, number> = { l: 1, gal_us: 3.785411784, gal_uk: 4.54609 };

/** Consumption in the unit the user prefers, from the car's volume per 100 of its distance. */
export function consumption(value: number, car: Data, category: string, prefs: Prefs): number {
  const unit = category === "electricity" ? "" : prefs.consumption;
  if (!unit || value <= 0) return value;
  const l100 = (value * LITRES[car.volume_unit]) / (car.distance_unit === "mi" ? KM : 1);
  if (unit === "l100") return l100;
  if (unit === "kml") return 100 / l100;
  return (100 / l100 / KM) * LITRES[unit === "mpg_us" ? "gal_us" : "gal_uk"];
}

export function consumptionUnit(car: Data, category: string, prefs: Prefs): string {
  const unit = category === "electricity" ? "" : prefs.consumption;
  const names: Record<string, string> = { l100: "l/100 km", kml: "km/l", mpg_us: "mpg (US)", mpg_uk: "mpg (UK)" };
  return names[unit ?? ""] ?? `${volumeUnit(car, category)}/100 ${car.distance_unit}`;
}

export const consumptionText = (value: number, car: Data, category: string, prefs: Prefs) => num(consumption(value, car, category, prefs), 1);

export const CATEGORY: Record<string, string> = {
  gasoline: "Petrol", diesel: "Diesel", gas: "LPG or CNG", electricity: "Electricity", additives: "Additives",
  fuel: "Fuel", service: "Service", tires: "Tyres", purchase: "Purchase", income: "Income",
  insurance: "Insurance", tax: "Tax", inspection: "Inspection", parking: "Parking", toll: "Tolls", wash: "Washing", fine: "Fines",
  accessories: "Accessories", other: "Other",
};

export const burned = (s: Series) => s.category !== "additives";
export const tireName = (v: Data) => [v.manufacturer, v.model].filter(Boolean).join(" ");
