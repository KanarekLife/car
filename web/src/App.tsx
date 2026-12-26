import { keepPreviousData, QueryClient, QueryClientProvider, useQuery } from "@tanstack/react-query";
import { createContext, useContext, useEffect, useState } from "react";
import { BrowserRouter, Link, Navigate, NavLink, Outlet, Route, Routes, useNavigate, useParams } from "react-router";
import { api, newID, start, sync, useStore, type Car, type Kind, type Report } from "./api";
import { RecordForm, type Editing } from "./Form";
import { today } from "./format";
import { CarPage } from "./pages/CarPage";
import { Calculator } from "./pages/Calculator";
import { Deadlines } from "./pages/Deadlines";
import { History } from "./pages/History";
import { Invite } from "./pages/Invite";
import { Log } from "./pages/Log";
import { Reports } from "./pages/Reports";
import { Road } from "./pages/Road";
import { Service } from "./pages/Service";
import { Settings } from "./pages/Settings";
import { Tires } from "./pages/Tires";
import { Trips } from "./pages/Trips";
import { CarContext, Toasts, useCar } from "./ui";

const queries = new QueryClient({ defaultOptions: { queries: { retry: 1, staleTime: 60_000 } } });

const EditContext = createContext<(e: Editing) => void>(() => {});
/** Opens the form for a new or an existing record of the current car. */
export const useEdit = () => useContext(EditContext);

export function useReport() {
  const { car, prefs } = useCar();
  const day = today();
  const guess = prefs.guess ? 1 : 0;
  return useQuery({
    queryKey: ["report", car.id, car.counter, guess, day],
    queryFn: () => api<Report>("GET", `/cars/${car.id}/report?today=${day}&guess=${guess}`),
    placeholderData: (old, query) => (query?.queryKey[1] === car.id ? keepPreviousData(old) : undefined),
  });
}

export function App() {
  return (
    <QueryClientProvider client={queries}>
      <Toasts>
        <BrowserRouter>
          <Loader />
        </BrowserRouter>
      </Toasts>
    </QueryClientProvider>
  );
}

function Loader() {
  const { loaded, me } = useStore();
  const [error, setError] = useState("");
  const load = () => {
    setError("");
    start().catch((e) => setError(e.message));
  };
  useEffect(load, []);
  useEffect(() => {
    const refresh = () => {
      if (document.visibilityState === "visible") sync().catch(() => {}); // the next one tries again
    };
    const timer = setInterval(refresh, 60_000);
    document.addEventListener("visibilitychange", refresh);
    return () => {
      clearInterval(timer);
      document.removeEventListener("visibilitychange", refresh);
    };
  }, []);
  const theme = me?.user.prefs.theme;
  useEffect(() => {
    if (theme) document.documentElement.dataset.theme = theme;
    else delete document.documentElement.dataset.theme;
  }, [theme]);
  if (error)
    return (
      <main className="narrow">
        <h1>Can't load your cars</h1>
        <p>{error}</p>
        <button className="action" onClick={load}>
          Try again
        </button>
      </main>
    );
  if (!loaded) return <main className="narrow">Loading</main>;
  return (
    <Routes>
      <Route path="/" element={<Home />} />
      <Route path="/settings" element={<Plain><Settings /></Plain>} />
      <Route path="/new" element={<Plain><Welcome /></Plain>} />
      <Route path="/invite/:code" element={<Plain><Invite /></Plain>} />
      <Route path="/car/:id" element={<CarShell />}>
        <Route index element={<Road />} />
        <Route path="log" element={<Log />} />
        <Route path="reports" element={<Reports />} />
        <Route path="service" element={<Service />} />
        <Route path="trips" element={<Trips />} />
        <Route path="tyres" element={<Tires />} />
        <Route path="deadlines" element={<Deadlines />} />
        <Route path="calculator" element={<Calculator />} />
        <Route path="history" element={<History />} />
        <Route path="about" element={<CarPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

function Home() {
  const { cars, me } = useStore();
  const first = cars.find((c) => c.id === me!.user.prefs.default_car) ?? cars.find((c) => !c.data.sold_date) ?? cars[0];
  return <Navigate to={first ? `/car/${first.id}` : "/new"} replace />;
}

function Plain({ children }: { children: React.ReactNode }) {
  return (
    <>
      <nav className="top">
        <Link to="/" className="brand">
          Car
        </Link>
        <NavLink to="/settings">Settings</NavLink>
      </nav>
      {children}
    </>
  );
}

const blank = (): Car => ({ id: newID(), role: "owner", counter: 0, data: {}, records: [] });

function Welcome() {
  const { cars } = useStore();
  const [car, setCar] = useState<Car | null>(null);
  const navigate = useNavigate();
  return (
    <main className="narrow">
      <h1>{cars.length ? "Add a car" : "Add your first car"}</h1>
      <p className="lead">Start with an empty log, or bring your records along from Autu Mandu, CarBudget or a backup.</p>
      <p className="buttons">
        <button className="action" onClick={() => setCar(blank())}>
          Enter a car
        </button>
        <Link className="button" to="/settings#import">
          Import a file
        </Link>
      </p>
      {car && <RecordForm car={car} kind="car" onClose={() => setCar(null)} onSaved={(id) => navigate(`/car/${id}`)} />}
    </main>
  );
}

const ADD: [Kind, string][] = [
  ["refueling", "Refueling"], ["cost", "Cost"], ["service", "Service"], ["trip", "Trip"], ["reminder", "Deadline"], ["odometer", "Odometer reading"], ["tires", "Tyres"],
];

export function AddMenu() {
  const edit = useEdit();
  const [open, setOpen] = useState(false);
  return (
    <div className="menu" onKeyDown={(e) => e.key === "Escape" && setOpen(false)} onBlur={(e) => !e.currentTarget.contains(e.relatedTarget) && setOpen(false)}>
      <button type="button" aria-expanded={open} onClick={() => setOpen(!open)}>
        Add other
      </button>
      {open && (
        <div>
          {ADD.slice(1).map(([kind, name]) => (
            <button
              key={kind}
              type="button"
              onClick={() => {
                setOpen(false);
                edit({ kind });
              }}
            >
              {name}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}

function CarShell() {
  const { id } = useParams();
  const { cars, me } = useStore();
  const navigate = useNavigate();
  const [editing, setEditing] = useState<Editing | null>(null);
  const car = cars.find((c) => c.id === id);
  useEffect(() => {
    if (car) document.title = `${car.data.name}, Car`;
  }, [car?.data.name]);
  if (!car) return <Navigate to="/" replace />;
  const link = (path: string, name: string) => <NavLink to={`/car/${car.id}${path}`} end={!path}>{name}</NavLink>;
  return (
    <CarContext value={{ car, prefs: me!.user.prefs, canEdit: car.role !== "viewer" }}>
      <EditContext value={setEditing}>
        <nav className="top">
          {cars.length > 1 ? (
            <select className="brand" aria-label="Car" value={car.id} onChange={(e) => navigate(`/car/${e.target.value}`)}>
              {cars.map((c) => (
                <option key={c.id} value={c.id}>
                  {c.data.name}
                </option>
              ))}
            </select>
          ) : (
            <Link to="/" className="brand">
              Car
            </Link>
          )}
          {link("", "Road")}
          {link("/log", "Log")}
          {link("/reports", "Reports")}
          {link("/service", "Service book")}
          {link("/trips", "Trips")}
          {link("/tyres", "Tyres")}
          {link("/about", "Car")}
          <NavLink to="/settings">Settings</NavLink>
        </nav>
        <Outlet key={car.id} />
        {editing && <RecordForm key={editing.record?.id ?? editing.kind} {...editing} car={car} onClose={() => setEditing(null)} />}
      </EditContext>
    </CarContext>
  );
}
