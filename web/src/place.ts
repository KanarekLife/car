// Recognises a station by where earlier refuelings took place.
import type { Car } from "./api";

export type Place = { lat: number; lon: number };
const NEAR = 300; // metres

export function metres(a: Place, b: Place): number {
  const rad = Math.PI / 180;
  const x = (b.lon - a.lon) * rad * Math.cos(((a.lat + b.lat) / 2) * rad);
  return Math.hypot(x, (b.lat - a.lat) * rad) * 6_371_000;
}

export function nearestStation(car: Car, at: Place): string | undefined {
  let best: { name: string; d: number } | undefined;
  for (const { kind, data } of car.records) {
    if (kind !== "refueling" || data.lat === undefined || data.lon === undefined || !data.station) continue;
    const d = metres(at, data as Place);
    if (d <= NEAR && (!best || d < best.d)) best = { name: data.station, d };
  }
  return best?.name;
}

export const position = () =>
  new Promise<Place>((resolve, reject) =>
    navigator.geolocation.getCurrentPosition(
      (p) => resolve({ lat: Number(p.coords.latitude.toFixed(5)), lon: Number(p.coords.longitude.toFixed(5)) }),
      () => reject(new Error("Your location isn't available. Check the browser's permission for this site.")),
      { timeout: 10_000, enableHighAccuracy: true },
    ),
  );
