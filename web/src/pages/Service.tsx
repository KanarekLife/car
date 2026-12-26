import { useState } from "react";
import { useEdit } from "../App";
import { newest, of } from "../fields";
import { date, money, num, today } from "../format";
import { Empty, Modal, useCar } from "../ui";

export function Service() {
  const { car, canEdit } = useCar();
  const edit = useEdit();
  const [report, setReport] = useState(false);
  const c = car.data;
  const list = newest(of(car, "service"));
  const covered = (v: any) => (v.warranty_until || v.warranty_odometer !== undefined) && (!v.warranty_until || v.warranty_until >= today());
  return (
    <main className="page">
      <div className="title">
        <h1>Service book</h1>
        <div className="buttons">
          {canEdit && (
            <button className="action" onClick={() => edit({ kind: "service" })}>
              Add service
            </button>
          )}
          <button onClick={() => setReport(true)}>Report for a buyer</button>
        </div>
      </div>
      {list.length === 0 && <Empty>No services yet. Add the last one you remember to start the book.</Empty>}
      {list.map((r) => {
        const v = r.data;
        return (
          <article key={r.id} className="card">
            <div className="title">
              <h2>{v.title}</h2>
              {canEdit && (
                <button className="link" onClick={() => edit({ kind: "service", record: r })}>
                  Edit
                </button>
              )}
            </div>
            <p>
              {[date(v.date), v.odometer !== undefined && `${num(v.odometer)} ${c.distance_unit}`, v.workshop, v.amount && money(v.amount, c.currency)].filter(Boolean).join(", ")}
            </p>
            {v.parts?.length > 0 && (
              <ul>
                {v.parts.map((p: any, i: number) => (
                  <li key={i}>
                    {[p.quantity > 1 ? `${p.quantity} × ${p.name}` : p.name, p.number, p.price && money(p.price, c.currency)].filter(Boolean).join(", ")}
                  </li>
                ))}
              </ul>
            )}
            {(v.warranty_until || v.warranty_odometer !== undefined) && (
              <p className={covered(v) ? "" : "muted"}>
                {covered(v) ? "Warranty until " : "Warranty ended "}
                {[v.warranty_until && date(v.warranty_until), v.warranty_odometer !== undefined && `${num(v.warranty_odometer)} ${c.distance_unit}`].filter(Boolean).join(" or ")}
              </p>
            )}
            {v.note && <p className="pre">{v.note}</p>}
            {v.attachments?.map((a: any) => (
              <a key={a.id} className="attachment" href={`/api/cars/${car.id}/files/${a.id}`} target="_blank" rel="noreferrer">
                {a.name}
              </a>
            ))}
          </article>
        );
      })}
      {report && <SaleReport onClose={() => setReport(false)} />}
    </main>
  );
}

export function SaleReport({ onClose }: { onClose: () => void }) {
  const { car } = useCar();
  const [costs, setCosts] = useState(false);
  const [fuel, setFuel] = useState(true);
  return (
    <Modal title="Report for a buyer" onClose={onClose}>
      <div className="body">
        <p>A PDF with the service book, tyres and the odometer for every month. Warnings about odometer readings are included.</p>
        <label className="check">
          <input type="checkbox" checked={fuel} onChange={(e) => setFuel(e.target.checked)} />
          <span>List every refueling</span>
        </label>
        <label className="check">
          <input type="checkbox" checked={costs} onChange={(e) => setCosts(e.target.checked)} />
          <span>Show prices</span>
        </label>
      </div>
      <footer>
        <button onClick={onClose}>Cancel</button>
        <a className="button action" href={`/api/cars/${car.id}/history.pdf?today=${today()}&costs=${costs ? 1 : 0}&fuel=${fuel ? 1 : 0}`} onClick={onClose}>
          Download PDF
        </a>
      </footer>
    </Modal>
  );
}
