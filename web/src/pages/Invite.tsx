import { useQuery } from "@tanstack/react-query";
import { useNavigate, useParams } from "react-router";
import { api, sync } from "../api";
import { useRun } from "../ui";

export function Invite() {
  const { code } = useParams();
  const run = useRun();
  const navigate = useNavigate();
  const { data, error } = useQuery({
    queryKey: ["invite", code],
    queryFn: () => api<{ car: string; from: string; role: string }>("GET", `/invites/${code}`),
    retry: false,
    refetchOnWindowFocus: false,
  });
  if (error)
    return (
      <main className="narrow">
        <h1>This invitation doesn't work</h1>
        <p>It was used already or is older than 7 days. Ask for a new link.</p>
      </main>
    );
  if (!data) return null;
  return (
    <main className="narrow">
      <h1>{data.from} shares {data.car} with you</h1>
      <p className="lead">You will be able to {data.role === "viewer" ? "see its records" : "see and change its records"}.</p>
      <button className="action" disabled={run.busy}
        onClick={() => run(async () => {
          const { car_id } = await api("POST", `/invites/${code}`);
          await sync();
          navigate(`/car/${car_id}`);
        })}>
        Accept
      </button>
    </main>
  );
}
