import { useInfiniteQuery } from "@tanstack/react-query";
import { api, sync } from "../api";
import { fieldsOf, NAMES } from "../fields";
import { num } from "../format";
import { Empty, useCar, useRun, useToast } from "../ui";

type Change = {
  id: number; record_id: string; kind: keyof typeof NAMES; op: "create" | "update" | "delete";
  before: Record<string, any>; after: Record<string, any>; user: string; source: string; undone: boolean; at: string; label: string;
};
const SOURCE: Record<string, string> = { web: "on the web", android: "on Android", agent: "by an AI agent", import: "from an import" };
const VERB = { create: "added", update: "changed", delete: "deleted" };

export function History() {
  const { car, canEdit } = useCar();
  const run = useRun();
  const toast = useToast();
  const q = useInfiniteQuery({
    queryKey: ["changes", car.id, car.counter],
    queryFn: ({ pageParam }) => api<Change[]>("GET", `/cars/${car.id}/changes?before=${pageParam}`),
    initialPageParam: 0,
    getNextPageParam: (last) => (last.length === 50 ? last[49].id : undefined),
  });
  const list = q.data?.pages.flat() ?? [];
  const show = (c: Change, key: string, x: any) => {
    if (x === null || x === undefined) return "empty";
    const f = fieldsOf(c.kind, car).find((f) => f.key === key);
    if (Array.isArray(x)) return `${x.length} ${x.length === 1 ? "item" : "items"}`;
    if (x === true) return "yes";
    if (f?.type === "money") return num(x / 100, 2);
    if (f?.type === "volume") return num(x / 1000, 2);
    if (f?.options) return f.options.find(([k]) => k === x)?.[1] ?? String(x);
    return typeof x === "number" ? num(x) : String(x).slice(0, 80);
  };
  return (
    <main className="page">
      <h1>Change history</h1>
      <p className="lead">Every change by you, the people you share with, and AI agents.</p>
      {q.error && <p className="error">{q.error.message}</p>}
      {q.data && list.length === 0 && <Empty>No changes yet.</Empty>}
      {list.map((c) => {
        const fields = fieldsOf(c.kind, car);
        const name = (k: string) => fields.find((f) => f.key === k)?.label ?? k.replaceAll("_", " ");
        return (
          <article key={c.id} className={c.undone ? "card muted" : "card"}>
            <div className="title">
              <p>
                <b>
                  {NAMES[c.kind]}
                  {c.label && ` ${c.label}`}
                </b>{" "}
                {VERB[c.op]} {SOURCE[c.source] ?? c.source}
                {c.user && `, ${c.user}`}, {new Date(c.at).toLocaleString("en-GB", { dateStyle: "medium", timeStyle: "short" })}
              </p>
              {c.undone ? (
                <span>Undone</span>
              ) : (
                canEdit &&
                !(c.kind === "car" && c.op !== "update") && (
                  <button
                    disabled={run.busy}
                    onClick={() =>
                      run(async () => {
                        await api("POST", `/cars/${car.id}/changes/${c.id}/undo`);
                        await sync();
                        await q.refetch();
                        toast({ text: "Change undone" });
                      })
                    }
                  >
                    Undo
                  </button>
                )
              )}
            </div>
            {c.op === "update" && (
              <ul>
                {Object.keys(c.after).map((k) => (
                  <li key={k}>
                    {name(k)}: {show(c, k, c.before[k])} → {show(c, k, c.after[k])}
                  </li>
                ))}
              </ul>
            )}
          </article>
        );
      })}
      {q.hasNextPage && (
        <button disabled={q.isFetchingNextPage} onClick={() => q.fetchNextPage()}>
          Show more
        </button>
      )}
    </main>
  );
}
