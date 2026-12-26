// What each kind of record consists of, for the form that edits all of them.
import type { Car, Data, Kind, Rec } from "./api";
import { CATEGORY, now, num, today, tireName, volumeName } from "./format";

export type Type = "text" | "note" | "date" | "moment" | "time" | "int" | "money" | "volume" | "decimal" | "percent" | "select" | "check" | "list" | "files" | "color";
export type Field = {
  key: string;
  label: string;
  type: Type;
  required?: boolean;
  options?: [string, string][];
  suggest?: string[];
  hint?: string;
  half?: boolean;
  show?: (v: Data) => boolean;
  fields?: Field[]; // of a list
  item?: string; // what an entry of the list is called
  group?: string; // starts a section that is closed at first
};

export const NAMES: Record<Kind, string> = {
  car: "Car", refueling: "Refueling", cost: "Cost", service: "Service", tires: "Tyres", reminder: "Deadline", trip: "Trip", odometer: "Odometer reading",
};

export const of = (car: Car, kind: Kind): Rec[] => car.records.filter((r) => r.kind === kind);

/** Values used before, the most used first. */
export function used(car: Car, kind: Kind, field: string): string[] {
  const count = new Map<string, number>();
  for (const r of of(car, kind)) if (r.data[field]) count.set(r.data[field], (count.get(r.data[field]) ?? 0) + 1);
  return [...count].sort((a, b) => b[1] - a[1]).map(([v]) => v);
}

/** The highest known reading, as on the server. */
export function odometer(car: Car): number {
  let o = car.data.initial_odometer ?? 0;
  const see = (n?: number) => {
    if (n !== undefined && n > o) o = n;
  };
  for (const { data: d } of car.records) {
    see(d.odometer);
    see(d.odometer_start);
    see(d.odometer_end);
    for (const m of d.mounts ?? []) {
      see(m.odometer);
      see(m.off_odometer);
    }
  }
  return o;
}

export const newest = (list: Rec[], field = "date") => list.toSorted((a, b) => String(b.data[field]).localeCompare(String(a.data[field])) || (b.data.odometer ?? 0) - (a.data.odometer ?? 0));

const options = (...keys: string[]): [string, string][] => keys.map((k) => [k, CATEGORY[k]]);
export const FUELS = options("gasoline", "diesel", "gas", "electricity", "additives");

export function fieldsOf(kind: Kind, car: Car): Field[] {
  const c = car.data;
  const unit = c.distance_unit;
  const electric = (v: Data) => v.category === "electricity";
  switch (kind) {
    case "refueling":
      return [
        { key: "odometer", label: `Odometer, ${unit}`, type: "int", required: true },
        { key: "volume", label: volumeName(c), type: "volume", required: true, half: true },
        { key: "$price", label: "Price per unit", type: "decimal", half: true },
        { key: "total", label: "Total", type: "money", required: true, half: true },
        { key: "category", label: "Energy", type: "select", required: true, options: FUELS, half: true },
        { key: "partial", label: "Not filled up", type: "check", hint: "Consumption is then calculated at the next full tank" },
        { key: "start_level", label: "Level before, %", type: "percent", half: true, show: electric },
        { key: "end_level", label: "Level after, %", type: "percent", half: true, show: electric },
        { key: "station", label: "Station", type: "text", suggest: used(car, "refueling", "station"), half: true },
        { key: "fuel", label: "Fuel name", type: "text", suggest: used(car, "refueling", "fuel"), half: true, hint: "Such as PB95" },
        { key: "tank_id", label: "Tank", type: "select", show: () => (c.tanks?.length ?? 0) > 1, options: [["", "Not set"], ...(c.tanks ?? []).map((t: Data) => [t.id, t.name || CATEGORY[t.category]])] as [string, string][] },
        { key: "date", label: "Date and time", type: "moment", required: true },
        { key: "note", label: "Note", type: "note" },
        { key: "attachments", label: "Receipts", type: "files" },
      ];
    case "cost":
      return [
        { key: "title", label: "What for", type: "text", required: true, suggest: used(car, "cost", "title") },
        { key: "amount", label: "Amount", type: "money", required: true, half: true, hint: "Below zero for income" },
        { key: "category", label: "Category", type: "select", required: true, half: true, options: options("insurance", "tax", "inspection", "parking", "toll", "wash", "fine", "accessories", "other") },
        { key: "date", label: "Date", type: "date", required: true, half: true },
        { key: "odometer", label: `Odometer, ${unit}`, type: "int", half: true },
        { key: "recurrence", label: "Repeats", type: "select", half: true, options: [["", "Never"], ["day", "Daily"], ["month", "Monthly"], ["quarter", "Quarterly"], ["year", "Yearly"]] },
        { key: "every", label: "Every how many", type: "int", half: true, show: (v) => !!v.recurrence, hint: "2 with Monthly means every other month" },
        { key: "end_date", label: "Until", type: "date", half: true, show: (v) => !!v.recurrence },
        { key: "split", label: "Spread over the months it covers", type: "check", show: (v) => !!v.recurrence && v.recurrence !== "day" },
        { key: "note", label: "Note", type: "note" },
        { key: "attachments", label: "Documents", type: "files" },
      ];
    case "service":
      return [
        { key: "title", label: "What was done", type: "text", required: true, suggest: used(car, "service", "title") },
        { key: "date", label: "Date", type: "date", required: true, half: true },
        { key: "odometer", label: `Odometer, ${unit}`, type: "int", half: true },
        { key: "amount", label: "Total price", type: "money", half: true },
        { key: "workshop", label: "Workshop", type: "text", half: true, suggest: used(car, "service", "workshop") },
        {
          key: "reminder_id", label: "Deadline this deals with", type: "select", hint: "It starts over from this date and odometer",
          options: [["", "None"], ...of(car, "reminder").filter((r) => !r.data.done_date).map((r) => [r.id, r.data.title])] as [string, string][],
        },
        {
          key: "parts", label: "Parts", type: "list", item: "part",
          fields: [
            { key: "name", label: "Part", type: "text", required: true },
            { key: "number", label: "Part number", type: "text" },
            { key: "quantity", label: "Quantity", type: "int" },
            { key: "price", label: "Price", type: "money" },
          ],
        },
        { key: "warranty_until", label: "Warranty until", type: "date", half: true },
        { key: "warranty_odometer", label: `Warranty until, ${unit}`, type: "int", half: true },
        { key: "note", label: "Note", type: "note" },
        { key: "attachments", label: "Invoices and photos", type: "files" },
      ];
    case "tires":
      return [
        { key: "manufacturer", label: "Manufacturer", type: "text", required: true, half: true },
        { key: "model", label: "Model", type: "text", half: true },
        { key: "season", label: "Season", type: "select", half: true, options: [["", "Not set"], ["summer", "Summer"], ["winter", "Winter"], ["all", "All seasons"]] },
        { key: "quantity", label: "Number of tyres", type: "int", required: true, half: true },
        { key: "size", label: "Size", type: "text", half: true, hint: "Such as 225/50 R17" },
        { key: "dot", label: "DOT code", type: "text", half: true, hint: "The last four digits: week and year made" },
        { key: "bought_date", label: "Bought", type: "date", required: true, half: true },
        { key: "price", label: "Price of the set", type: "money", half: true },
        { key: "trashed_date", label: "Disposed of", type: "date", half: true },
        {
          key: "mounts", label: "Times on the car", type: "list", item: "period",
          fields: [
            { key: "date", label: "Put on", type: "date", required: true },
            { key: "odometer", label: "At", type: "int", required: true },
            { key: "off_date", label: "Taken off", type: "date" },
            { key: "off_odometer", label: "At", type: "int" },
          ],
        },
        { key: "note", label: "Note", type: "note" },
      ];
    case "reminder":
      return [
        { key: "title", label: "What is due", type: "text", required: true, half: true, suggest: ["Oil change", "Inspection", "Insurance", "Timing belt", "Brake fluid"] },
        { key: "type", label: "Kind", type: "select", half: true, options: [["", "Other"], ["service", "Service"], ["inspection", "Inspection"], ["insurance", "Insurance"], ["tax", "Tax"]] },
        { key: "due_date", label: "On a date", type: "date", hint: "Or repeat it with the fields below. When both are set, the repeat starts after this date" },
        { key: "after_count", label: "Every", type: "int", half: true },
        { key: "after_unit", label: "Unit", type: "select", half: true, options: [["", "Not by time"], ["day", "Days"], ["month", "Months"], ["year", "Years"]] },
        { key: "after_distance", label: `Every, ${unit}`, type: "int", hint: "With a time as well, whichever comes first counts" },
        { key: "start_date", label: "Counted from", type: "date", required: true, half: true },
        { key: "start_odometer", label: `Counted from, ${unit}`, type: "int", required: true, half: true },
        { key: "note", label: "Note", type: "note" },
      ];
    case "trip":
      return [
        { key: "route", label: "Route", type: "text", required: true, suggest: used(car, "trip", "route") },
        { key: "purpose", label: "Purpose", type: "text", half: true, suggest: used(car, "trip", "purpose") },
        { key: "$type", label: "Kind of trip", type: "select", half: true, options: [["private", "Private"], ["business", "Business"], ["commute", "Commute"], ["mixed", "Mixed"]] },
        { key: "odometer_start", label: `Start, ${unit}`, type: "int", required: true, half: true },
        { key: "odometer_end", label: `End, ${unit}`, type: "int", half: true, hint: "Leave empty while on the way" },
        { key: "business", label: `Business, ${unit}`, type: "int", half: true, show: (v) => v.$type === "mixed" },
        { key: "private", label: `Private, ${unit}`, type: "int", half: true, show: (v) => v.$type === "mixed" },
        { key: "commute", label: `Commute, ${unit}`, type: "int", half: true, show: (v) => v.$type === "mixed" },
        { key: "date", label: "Date", type: "date", required: true, half: true },
        { key: "time_start", label: "Left at", type: "time", half: true },
        { key: "date_end", label: "Arrived on", type: "date", half: true, hint: "If not the same day" },
        { key: "time_end", label: "Arrived at", type: "time", half: true },
        { key: "driver", label: "Driver", type: "text", half: true, suggest: used(car, "trip", "driver"), group: "More" },
        { key: "occupants", label: "People in the car", type: "int", half: true },
        { key: "companies", label: "Companies visited", type: "text", suggest: used(car, "trip", "companies") },
        { key: "cargo", label: "Cargo", type: "text", suggest: used(car, "trip", "cargo") },
        { key: "fuel_volume", label: `Fuel, ${volumeName(c).toLowerCase()}`, type: "volume", half: true },
        { key: "fuel_cost", label: "Fuel cost", type: "money", half: true },
        { key: "other_cost", label: "Other costs", type: "money", half: true },
        { key: "other_cost_note", label: "What for", type: "text", half: true },
        {
          key: "refueling_id", label: "Refueling on this trip", type: "select",
          options: [["", "None"], ...newest(of(car, "refueling")).slice(0, 30).map((r) => [r.id, `${r.data.date.slice(0, 10)}, ${num(r.data.odometer)} ${unit}`])] as [string, string][],
        },
        { key: "note", label: "Note", type: "note" },
      ];
    case "odometer":
      return [
        { key: "odometer", label: `Odometer, ${unit}`, type: "int", required: true, half: true },
        { key: "date", label: "Date", type: "date", required: true, half: true },
        { key: "note", label: "Note", type: "note" },
      ];
    case "car":
      return [
        { key: "name", label: "Name", type: "text", required: true },
        { key: "make", label: "Make", type: "text", half: true },
        { key: "model", label: "Model", type: "text", half: true },
        { key: "year", label: "Year", type: "int", half: true },
        { key: "plate", label: "Registration", type: "text", half: true },
        { key: "vin", label: "VIN", type: "text", half: true },
        { key: "color", label: "Colour", type: "color", half: true },
        { key: "currency", label: "Currency", type: "text", required: true, half: true, suggest: ["PLN", "EUR", "USD", "GBP", "CHF", "CZK"] },
        { key: "distance_unit", label: "Distance", type: "select", required: true, half: true, options: [["km", "Kilometres"], ["mi", "Miles"]] },
        { key: "volume_unit", label: "Volume", type: "select", required: true, half: true, options: [["l", "Litres"], ["gal_us", "Gallons (US)"], ["gal_uk", "Gallons (UK)"]] },
        { key: "initial_odometer", label: "Odometer when you got it", type: "int", required: true, half: true },
        { key: "purchase_date", label: "Bought on", type: "date", half: true },
        { key: "purchase_price", label: "Price paid", type: "money", half: true },
        { key: "amortization_months", label: "Spread the price over, months", type: "int", half: true, hint: "In cost reports; empty counts it all at once" },
        { key: "num_tires", label: "Number of wheels", type: "int", half: true },
        { key: "current_value", label: "Worth now", type: "money", half: true, hint: "Estimated when empty" },
        { key: "current_value_date", label: "Valued on", type: "date", half: true },
        { key: "sold_date", label: "Sold on", type: "date", half: true, hint: "Ends the car's reports on that day" },
        { key: "sale_price", label: "Sold for", type: "money", half: true },
        {
          key: "tanks", label: "Tanks and batteries", type: "list", item: "tank",
          fields: [
            { key: "category", label: "Energy", type: "select", required: true, options: FUELS.slice(0, 4) },
            { key: "name", label: "Name", type: "text" },
            { key: "capacity", label: "Capacity", type: "volume" },
          ],
        },
        { key: "note", label: "Note", type: "note" },
      ];
  }
}

/** The values a new record starts with. */
export function initial(kind: Kind, car: Car): Data {
  const o = odometer(car);
  switch (kind) {
    case "refueling": {
      const last = newest(of(car, "refueling"))[0]?.data;
      return {
        date: now(), odometer: o, category: last?.category ?? car.data.tanks?.[0]?.category ?? "gasoline",
        ...(last?.fuel && { fuel: last.fuel }), ...(last?.station && { station: last.station }), ...(last?.tank_id && { tank_id: last.tank_id }),
      };
    }
    case "cost":
      return { date: today(), category: "other" };
    case "service":
      return { date: today(), odometer: o };
    case "tires":
      return { bought_date: today(), quantity: car.data.num_tires || 4 };
    case "reminder":
      return { start_date: today(), start_odometer: o };
    case "trip": {
      const d = new Date();
      return { date: today(d), time_start: now(d).slice(11), odometer_start: o, ...(used(car, "trip", "driver")[0] && { driver: used(car, "trip", "driver")[0] }) };
    }
    case "odometer":
      return { date: today(), odometer: o };
    case "car":
      return { currency: "PLN", distance_unit: "km", volume_unit: "l", num_tires: 4 };
  }
}

/** A deadline that was dealt with (Reminder.Done in internal/car). */
export function completed(v: Data, date: string, at: number): Data {
  const { snoozed_until: _s, dismissed: _d, due_date, ...rest } = v;
  if (!v.after_count && !v.after_distance) return { ...rest, ...(due_date && { due_date }), done_date: date };
  return { ...rest, start_date: date, start_odometer: at };
}

export { tireName };
