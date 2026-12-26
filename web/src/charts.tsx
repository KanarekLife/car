import { useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { num } from "./format";

function useWidth() {
  const ref = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(600);
  useLayoutEffect(() => {
    const o = new ResizeObserver(([e]) => setWidth(Math.max(240, e.contentRect.width)));
    o.observe(ref.current!);
    return () => o.disconnect();
  }, []);
  return [ref, width] as const;
}

/** Round steps that cover a range. */
export function ticks(lo: number, hi: number, count = 4): number[] {
  if (hi <= lo) {
    hi = lo + Math.max(1, Math.abs(lo) * 0.1);
  }
  const raw = (hi - lo) / count;
  const p = 10 ** Math.floor(Math.log10(raw));
  const step = [1, 2, 2.5, 5, 10].map((m) => m * p).find((s) => s >= raw * 0.999)!;
  const out = [];
  for (let v = Math.floor(lo / step + 1e-9) * step; ; v += step) {
    out.push(Number(v.toPrecision(12)));
    if (v >= hi - step * 1e-9) return out;
  }
}

const digits = (t: number[]) => (t.some((v) => Math.abs(v * 10 - Math.round(v * 10)) > 1e-6) ? 2 : t.some((v) => !Number.isInteger(v)) ? 1 : 0);

export type Table = { head: string[]; rows: ReactNode[][] };

export function Figure({ title, note, table, children }: { title: string; note?: ReactNode; table: Table; children: ReactNode }) {
  const [asTable, setAsTable] = useState(false);
  return (
    <figure>
      <figcaption>
        <h2>{title}</h2>
        <button type="button" className="link" aria-pressed={asTable} onClick={() => setAsTable(!asTable)}>
          {asTable ? "Chart" : "Table"}
        </button>
      </figcaption>
      {note && <p className="lead">{note}</p>}
      {asTable ? <DataTable {...table} /> : children}
    </figure>
  );
}

export function DataTable({ head, rows }: Table) {
  return (
    <div className="scroll">
      <table>
        <thead>
          <tr>
            {head.map((h) => (
              <th key={h}>{h}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map((r, i) => (
            <tr key={i}>
              {r.map((c, k) => (
                <td key={k}>{c}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export type LinePoint = { x: number; y: number; tip: ReactNode; faint?: boolean };

/** One series over time. The lowest, highest and last values are written at their points. */
export function LineChart({ points, xLabel, label = (v) => num(v, 1), height = 260, zero }: {
  points: LinePoint[];
  xLabel: (x: number) => string;
  label?: (v: number) => string;
  height?: number;
  zero?: boolean;
}) {
  const [ref, width] = useWidth();
  const [at, setAt] = useState<number | null>(null);
  const ys = points.map((p) => p.y);
  const t = ticks(zero ? 0 : Math.min(...ys), Math.max(...ys));
  const [lo, hi] = [t[0], t[t.length - 1]];
  const x0 = points[0].x;
  const x1 = Math.max(points[points.length - 1].x, x0 + 1);
  const L = 14 + Math.max(...t.map((v) => num(v, digits(t)).length)) * 8;
  const R = 26;
  const X = (x: number) => L + ((x - x0) / (x1 - x0)) * (width - L - R);
  const Y = (y: number) => height - 44 - ((y - lo) / (hi - lo)) * (height - 70);
  const side = (x: number) => (x < L + 24 ? "start" : x > width - R - 24 ? "end" : "middle");
  const last = points.length - 1;
  const low = ys.indexOf(Math.min(...ys));
  const high = ys.indexOf(Math.max(...ys));
  const marked = [last, high, low].filter((i, n, all) => all.indexOf(i) === n && (i === last || Math.abs(X(points[i].x) - X(points[last].x)) > 40));
  const nx = Math.max(2, Math.min(6, Math.floor(width / 110)));
  const xs = Array.from({ length: nx }, (_, i) => x0 + ((x1 - x0) * i) / (nx - 1));
  const move = (clientX: number, box: DOMRect) => {
    const x = clientX - box.left;
    let best = 0;
    points.forEach((p, i) => {
      if (Math.abs(X(p.x) - x) < Math.abs(X(points[best].x) - x)) best = i;
    });
    setAt(best);
  };
  return (
    <div className="chart" ref={ref}>
      <svg
        width={width}
        height={height}
        role="img"
        tabIndex={0}
        aria-label={`Line chart, last value ${label(points[last].y)}. Arrow keys move between points.`}
        onPointerMove={(e) => move(e.clientX, e.currentTarget.getBoundingClientRect())}
        onPointerDown={(e) => move(e.clientX, e.currentTarget.getBoundingClientRect())}
        onPointerLeave={() => setAt(null)}
        onBlur={() => setAt(null)}
        onKeyDown={(e) => {
          const step = { ArrowLeft: -1, ArrowRight: 1 }[e.key];
          if (!step) return;
          e.preventDefault();
          setAt(Math.min(last, Math.max(0, (at ?? (step > 0 ? -1 : last + 1)) + step)));
        }}
      >
        {t.map((v) => (
          <g key={v}>
            <line x1={L} x2={width - R} y1={Y(v)} y2={Y(v)} className="grid" />
            <text x={L - 8} y={Y(v) + 4} textAnchor="end">
              {num(v, digits(t))}
            </text>
          </g>
        ))}
        {xs.map((x, i) => (
          <text key={x} x={X(x)} y={height - 6} textAnchor={i === 0 ? "start" : i === nx - 1 ? "end" : "middle"}>
            {xLabel(x)}
          </text>
        ))}
        <polyline points={points.map((p) => `${X(p.x)},${Y(p.y)}`).join(" ")} className="line" />
        {at !== null && <line x1={X(points[at].x)} x2={X(points[at].x)} y1={20} y2={height - 44} className="cross" />}
        {marked.map((i) => (
          <g key={i}>
            <circle cx={X(points[i].x)} cy={Y(points[i].y)} r={5} className="dot" />
            <text x={X(points[i].x) + (side(X(points[i].x)) === "end" ? 6 : 0)} y={Y(points[i].y) + (points[i].y === ys[low] && ys[low] !== ys[high] ? 21 : -11)} textAnchor={side(X(points[i].x))} className="value">
              {label(points[i].y)}
            </text>
          </g>
        ))}
        {at !== null && <circle cx={X(points[at].x)} cy={Y(points[at].y)} r={6} className="dot" />}
      </svg>
      {at !== null && <Tip x={X(points[at].x)} y={Y(points[at].y)} width={width} children={points[at].tip} />}
    </div>
  );
}

const Tip = ({ x, y, width, children }: { x: number; y: number; width: number; children: ReactNode }) => (
  <div className="tip" style={{ top: Math.max(0, y - 20), ...(x > width / 2 ? { right: width - x + 14 } : { left: x + 14 }) }}>
    {children}
  </div>
);

export function ColumnChart({ bars, label, height = 240 }: { bars: { key: string; short: string; value: number; tip: ReactNode }[]; label: (v: number) => string; height?: number }) {
  const [ref, width] = useWidth();
  const [at, setAt] = useState<number | null>(null);
  const t = ticks(0, Math.max(1, ...bars.map((b) => b.value)));
  const hi = t[t.length - 1];
  const L = 14 + Math.max(...t.map((v) => num(v, digits(t)).length)) * 8;
  const slot = (width - L - 6) / bars.length;
  const w = Math.max(1, Math.min(34, slot - 2));
  const Y = (v: number) => height - 28 - (Math.max(0, v) / hi) * (height - 54);
  const top = bars.reduce((b, x, i) => (x.value > bars[b].value ? i : b), 0);
  const every = Math.ceil(46 / slot);
  return (
    <div className="chart" ref={ref}>
      <svg width={width} height={height} role="img" aria-label={`Column chart, highest value ${label(bars[top].value)}`} onPointerLeave={() => setAt(null)}>
        {t.map((v) => (
          <g key={v}>
            <line x1={L} x2={width} y1={Y(v)} y2={Y(v)} className="grid" />
            <text x={L - 8} y={Y(v) + 4} textAnchor="end">
              {num(v, digits(t))}
            </text>
          </g>
        ))}
        {bars.map((b, i) => {
          const x = L + slot * i + (slot - w) / 2;
          const y = Y(b.value);
          const r = Math.min(4, w / 2, Y(0) - y);
          return (
            <g key={b.key} onPointerEnter={() => setAt(i)} onPointerDown={() => setAt(i)}>
              <rect x={L + slot * i} y={0} width={slot} height={height} fill="transparent" />
              <path d={`M${x} ${Y(0)}V${y + r}q0 ${-r} ${r} ${-r}H${x + w - r}q${r} 0 ${r} ${r}V${Y(0)}Z`} className={at === null || at === i ? "bar" : "bar dim"} />
              {(bars.length - 1 - i) % every === 0 && (
                <text x={x + w / 2} y={height - 6} textAnchor="middle">
                  {b.short}
                </text>
              )}
              {i === top && at === null && b.value > 0 && (
                <text x={Math.min(width - 30, Math.max(L + 30, x + w / 2))} y={y - 8} textAnchor="middle" className="value">
                  {label(b.value)}
                </text>
              )}
            </g>
          );
        })}
      </svg>
      {at !== null && bars[at] && <Tip x={L + slot * (at + 0.5)} y={Y(bars[at].value)} width={width} children={bars[at].tip} />}
    </div>
  );
}

export function Bars({ rows }: { rows: { key: string; label: ReactNode; value: number; text: string }[] }) {
  const max = Math.max(1, ...rows.map((r) => r.value));
  return (
    <div className="bars">
      {rows.map((r) => (
        <div key={r.key}>
          <span>{r.label}</span>
          <i>
            <b style={{ width: `${(Math.max(0, r.value) / max) * 100}%` }} />
          </i>
          <em>{r.text}</em>
        </div>
      ))}
    </div>
  );
}
