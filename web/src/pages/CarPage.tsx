import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Link, useNavigate } from "react-router";
import { useEdit } from "../App";
import { api, sync, useStore, type Rec, type Role } from "../api";
import { CATEGORY, date, money, num, volumeUnit } from "../format";
import { Confirm, useCar, useRun, useToast } from "../ui";
import { SaleReport } from "./Service";

type Member = { user_id: string; name: string; role: Role };
const ROLE: Record<Role, string> = { owner: "Owner", editor: "Can edit", viewer: "Can view" };

export function CarPage() {
  const { car, canEdit } = useCar();
  const { me } = useStore();
  const edit = useEdit();
  const run = useRun();
  const toast = useToast();
  const navigate = useNavigate();
  const queries = useQueryClient();
  const [asking, setAsking] = useState<"" | "delete" | "leave" | "report">("");
  const [invite, setInvite] = useState("");
  const [role, setRole] = useState("editor");
  const members = useQuery({ queryKey: ["members", car.id], queryFn: () => api<Member[]>("GET", `/cars/${car.id}/members`) });
  const c = car.data;
  const owner = car.role === "owner";
  const record: Rec = car.records.find((r) => r.id === car.id)!;
  const reload = () => queries.invalidateQueries({ queryKey: ["members", car.id] });
  const facts = [
    ["Make and model", [c.make, c.model].filter(Boolean).join(" ")],
    ["Year", c.year],
    ["Registration", c.plate],
    ["VIN", c.vin],
    ["Bought", [c.purchase_date && date(c.purchase_date), c.purchase_price && money(c.purchase_price, c.currency, 0), c.initial_odometer && `at ${num(c.initial_odometer)} ${c.distance_unit}`].filter(Boolean).join(", ")],
    ["Sold", c.sold_date && [date(c.sold_date), c.sale_price && money(c.sale_price, c.currency, 0)].filter(Boolean).join(", ")],
    ["Tanks", (c.tanks ?? []).map((t: any) => `${t.name || CATEGORY[t.category]}${t.capacity ? ` ${num(t.capacity / 1000)} ${volumeUnit(c, t.category)}` : ""}`).join(", ")],
    ["Note", c.note],
  ].filter(([, v]) => v);
  return (
    <main className="page">
      <div className="title">
        <h1>
          {c.color && <i className="paint" style={{ background: c.color }} />}
          {c.name}
        </h1>
        {canEdit && <button onClick={() => edit({ kind: "car", record })}>Edit car</button>}
      </div>
      <dl>
        {facts.map(([k, v]) => (
          <div key={k}>
            <dt>{k}</dt>
            <dd className="pre">{v}</dd>
          </div>
        ))}
      </dl>
      <p className="buttons">
        <Link className="button" to="../history">
          Change history
        </Link>
        <button onClick={() => setAsking("report")}>Report for a buyer</button>
      </p>

      <h2>People</h2>
      {members.error && <p className="error">{members.error.message}</p>}
      {members.data?.map((m) => (
        <div key={m.user_id} className="line">
          <span>
            {m.name}
            {m.user_id === me!.user.id && " (you)"}
          </span>
          {owner && m.user_id !== me!.user.id ? (
            <>
              <select aria-label={`What ${m.name} can do`} value={m.role} disabled={run.busy}
                onChange={(e) => run(async () => (await api("PUT", `/cars/${car.id}/members/${m.user_id}`, { role: e.target.value }), await reload()))}>
                {Object.entries(ROLE).map(([k, l]) => (
                  <option key={k} value={k}>
                    {l}
                  </option>
                ))}
              </select>
              <button disabled={run.busy} onClick={() => run(async () => (await api("DELETE", `/cars/${car.id}/members/${m.user_id}`), await reload()))}>
                Remove
              </button>
            </>
          ) : (
            <span>{ROLE[m.role]}</span>
          )}
        </div>
      ))}
      {owner && (
        <div className="line">
          <select aria-label="What the invited person can do" value={role} onChange={(e) => setRole(e.target.value)}>
            <option value="editor">Can edit</option>
            <option value="viewer">Can view</option>
          </select>
          <button disabled={run.busy} onClick={() => run(async () => setInvite((await api("POST", `/cars/${car.id}/invites`, { role })).url))}>
            Make an invitation link
          </button>
        </div>
      )}
      {invite && (
        <p className="note">
          <code>{invite}</code>
          <button onClick={() => run(async () => (await navigator.clipboard.writeText(invite), toast({ text: "Link copied" })))}>Copy</button>
          <small>Works once, for 7 days. Whoever opens it first gets access.</small>
        </p>
      )}

      <h2>Remove</h2>
      {owner ? (
        <button className="danger" onClick={() => setAsking("delete")}>
          Delete this car
        </button>
      ) : (
        <button className="danger" onClick={() => setAsking("leave")}>
          Leave this car
        </button>
      )}
      {asking === "report" && <SaleReport onClose={() => setAsking("")} />}
      {asking === "delete" && (
        <Confirm title={`Delete ${c.name}?`} action="Delete car" onClose={() => setAsking("")}
          onConfirm={async () => {
            await sync([{ car_id: car.id, record_id: car.id, kind: "car", delete: true }]);
            navigate("/");
          }}>
          <p>It disappears with all its records for everyone you share it with. You can restore it in Settings.</p>
        </Confirm>
      )}
      {asking === "leave" && (
        <Confirm title={`Leave ${c.name}?`} action="Leave" onClose={() => setAsking("")}
          onConfirm={async () => {
            await api("DELETE", `/cars/${car.id}/members/${me!.user.id}`);
            await sync();
            navigate("/");
          }}>
          <p>You need a new invitation to see this car again.</p>
        </Confirm>
      )}
    </main>
  );
}
