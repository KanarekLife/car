import { createContext, useContext, useEffect, useRef, useState, type ReactNode } from "react";
import type { Car, Deadline, Prefs } from "./api";
import { num } from "./format";

export function Modal({ title, onClose, children, wide }: { title: string; onClose: () => void; children: ReactNode; wide?: boolean }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const d = ref.current!;
    if (!d.open) d.showModal();
    return () => d.close();
  }, []);
  return (
    <dialog
      ref={ref}
      className={wide ? "wide" : ""}
      aria-label={title}
      onCancel={(e) => {
        if (e.target !== ref.current) return;
        e.preventDefault();
        onClose();
      }}
    >
      <header>
        <h2>{title}</h2>
        <button type="button" className="icon" aria-label="Close" onClick={onClose}>
          ✕
        </button>
      </header>
      {children}
    </dialog>
  );
}

export function Confirm(p: { title: string; children: ReactNode; action: string; onConfirm: () => Promise<unknown>; onClose: () => void }) {
  const run = useRun();
  return (
    <Modal title={p.title} onClose={p.onClose}>
      <div className="body">{p.children}</div>
      <footer>
        <button type="button" onClick={p.onClose}>
          Cancel
        </button>
        <button type="button" className="danger" disabled={run.busy} onClick={() => run(async () => (await p.onConfirm(), p.onClose()))}>
          {p.action}
        </button>
      </footer>
    </Modal>
  );
}

// ---------- messages ----------

type Toast = { id: number; text: string; action?: { label: string; run: () => Promise<unknown> }; bad?: boolean };
const ToastContext = createContext<(t: Omit<Toast, "id">) => void>(() => {});
export const useToast = () => useContext(ToastContext);

export function Toasts({ children }: { children: ReactNode }) {
  const [list, setList] = useState<Toast[]>([]);
  const next = useRef(1);
  const [show] = useState(() => (t: Omit<Toast, "id">) => {
    const id = next.current++;
    setList((l) => [...l.slice(-2), { ...t, id }]);
    setTimeout(() => setList((l) => l.filter((x) => x.id !== id)), t.action ? 9000 : 6000);
  });
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    // Shown again for every message, to be above a dialog that opened since.
    if (box.current!.matches(":popover-open")) box.current!.hidePopover();
    if (list.length) box.current!.showPopover();
  }, [list]);
  return (
    <ToastContext value={show}>
      {children}
      <div className="toasts" role="status" popover="manual" ref={box}>
        {list.map((t) => (
          <div key={t.id} className={t.bad ? "toast bad" : "toast"}>
            {t.text}
            {t.action && (
              <button
                type="button"
                onClick={() => {
                  setList((l) => l.filter((x) => x.id !== t.id));
                  t.action!.run().catch((e) => show({ text: e.message, bad: true }));
                }}
              >
                {t.action.label}
              </button>
            )}
          </div>
        ))}
      </div>
    </ToastContext>
  );
}

/** Runs an action once at a time and shows what goes wrong. */
export function useRun() {
  const toast = useToast();
  const [busy, setBusy] = useState(false);
  const run = async (f: () => Promise<unknown>) => {
    setBusy(true);
    try {
      await f();
    } catch (e) {
      toast({ text: (e as Error).message, bad: true });
    } finally {
      setBusy(false);
    }
  };
  return Object.assign(run, { busy });
}

// ---------- pieces ----------

export function left(d: Deadline, unit: string): { n: string; unit: string }[] {
  const out = [];
  const late = (n: number) => (n < 0 ? " late" : "");
  if (d.distance_left !== undefined) out.push({ n: num(Math.abs(d.distance_left)), unit: unit + late(d.distance_left) });
  if (d.days_left !== undefined) out.push({ n: num(Math.abs(d.days_left)), unit: (Math.abs(d.days_left) === 1 ? "day" : "days") + late(d.days_left) });
  return out;
}

/** What is left, by whichever comes first. */
export function leftFirst(d: Deadline, unit: string) {
  const parts = left(d, unit);
  if (parts.length < 2) return parts[0];
  const byDistance = d.distance_left! <= 0 || (d.expected !== d.due_date && d.days_left! > 0);
  return parts[byDistance ? 0 : 1];
}

export function Sign({ children }: { children: ReactNode }) {
  return (
    <div className="sign">
      <div>{children}</div>
    </div>
  );
}

export function Post(p: { title: ReactNode; detail?: ReactNode; amount?: ReactNode; side?: ReactNode; onClick?: () => void; children?: ReactNode }) {
  const inner = (
    <>
      <b>{p.title}</b>
      <em>{p.amount}</em>
      <span>{p.detail}</span>
      <span>{p.side}</span>
      {p.children}
    </>
  );
  return p.onClick ? (
    <button type="button" className="post" onClick={p.onClick}>
      {inner}
    </button>
  ) : (
    <div className="post">{inner}</div>
  );
}

export const Empty = ({ children }: { children: ReactNode }) => <p className="empty">{children}</p>;

// ---------- context of a car's pages ----------

export type CarView = { car: Car; prefs: Prefs; canEdit: boolean };
export const CarContext = createContext<CarView>(null!);
export const useCar = () => useContext(CarContext);
