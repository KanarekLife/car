import { expect, test } from "vitest";
import { diff, merge } from "./api";
import { addDays, consumption, money, num, parse } from "./format";

test("numbers", () => {
  expect(num(148214)).toBe("148\u00a0214");
  expect(num(-1234.5, 2)).toBe("\u22121\u00a0234.50");
  expect(num(-0.001, 2)).toBe("0.00");
  expect(money(26795, "PLN")).toBe("267.95\u00a0zł");
  expect(parse("1 234,56")).toBe(1234.56);
  expect(parse("12x")).toBeNaN();
  expect(parse("")).toBeNaN();
  expect(addDays("2026-02-28", 1)).toBe("2026-03-01");
});

test("consumption units", () => {
  const km = { distance_unit: "km", volume_unit: "l" };
  expect(consumption(5, km, "diesel", { consumption: "kml" })).toBe(20);
  expect(consumption(10, km, "diesel", { consumption: "mpg_us" })).toBeCloseTo(23.52, 2);
  expect(consumption(10, km, "diesel", { consumption: "mpg_uk" })).toBeCloseTo(28.25, 2);
  expect(consumption(4, { distance_unit: "mi", volume_unit: "gal_us" }, "gasoline", { consumption: "mpg_us" })).toBeCloseTo(25, 9);
  expect(consumption(15, km, "electricity", { consumption: "mpg_us" })).toBe(15);
});

test("diff and merge", () => {
  expect(diff({ a: 1, b: [1], c: 2 }, { a: 1, b: [2] })).toEqual({ b: [2], c: null });
  const rec = (id: string, seq: number, data: object, deleted = false) => ({ id, car_id: "c", kind: "cost" as const, data, seq, deleted, updated_at: "" });
  const first = merge([], [{ id: "c", role: "owner", counter: 2, records: [rec("c", 1, { name: "V60" }), rec("x", 2, {})] }]);
  expect(first[0].data.name).toBe("V60");
  const second = merge(first, [{ id: "c", role: "owner", counter: 3, records: [rec("x", 3, {}, true)] }]);
  expect(second[0].records.map((r) => r.id)).toEqual(["c"]);
  expect(second[0].data.name).toBe("V60");
  expect(merge(second, [{ id: "c", role: "owner", counter: 3, records: [] }])[0]).toBe(second[0]);
  expect(merge(second, [])).toEqual([]);
});
