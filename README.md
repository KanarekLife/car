# Car

Everything about your car in one place: fuel, costs, service, tyres, trips and what is due next.
A Go server with a React web app, a native Android app that works fully offline, and an MCP server for AI agents.

![The road: deadlines on a sign, the car's history beneath it](docs/design/road.png)

- **Refuelings** with partial fills, dual-fuel cars and charging; consumption, prices and stations
- **Costs**, one-off or repeating, and income
- **Service book** with parts, workshop, warranty and invoices
- **Deadlines** by date or distance, with notifications, snooze and a home-screen widget
- **Trip journal** with business, private and commute distance; trip cost calculator
- **Tyre sets** with the distance each has been driven
- **Reports**: unusual consumption, forecast for the next year, what a kilometre really costs, and a PDF for a buyer
- **Several cars and people**: share a car to view or edit. Every change is in a history and can be undone
- **Import** from [Autu Mandu](https://github.com/juanro49/autu-mandu), CarBudget and trip journals; backup of everything
- **MCP** at `/mcp`: agents read, add and change records, but can't delete

## Run it

```sh
mise install
make build db
DATABASE_URL='postgres://car:car@127.0.0.1:5434/car?sslmode=disable' ./bin/car
```

Open <http://localhost:8088>. Without sign-in configured it serves only this computer. For a real installation see
[docs/release.md](docs/release.md) and `.env.example`.

## Read more

[API and sync](docs/api.md) · [Android](android/README.md) · [Contributing](CONTRIBUTING.md) ·
[Roadmap](docs/roadmap.md) · [Decisions](docs/adr)

[AGPL-3.0](LICENSE). The typeface is Overpass (SIL Open Font License 1.1).
