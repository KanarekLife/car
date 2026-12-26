# Roadmap

Car keeps everything about a car: fuel, costs, tyres, trips, service and
deadlines. Go server with an embedded React app, a native Android app and an MCP server.

## Decided (2026-12-26)

- **Baseline:** at least the functionality of [Autu Mandu](https://github.com/juanro49/autu-mandu).
- **Extras in the first full version:** service book and deadlines; insights and sale report.
- **MCP:** agents read everything and add or edit records. Every change is logged and
  can be undone. Agents can't delete cars or change settings.
- **Android:** fully offline. All car data is on the phone; records sync one by one.
- **Design:** "Road", shared by web and Android: deadlines are a green road sign with
  distances, history runs down the road beneath it (docs/design/road.png).
- **Users:** several. Everyone has their own cars and can share a car with others.
- Stack and delivery: PostgreSQL, additive migrations, mise, release-please, GHCR,
  signed APK.
- Sign-in with OpenID Connect only; per-device tokens for Android.
- `/mcp`: official Go SDK, OAuth, client registration.
- Money in integer minor units; one odometer timeline fed by every record.

## Built

The server, web app, MCP server and Android app, with all of the above.

## Ideas

- Polish translation (the apps are in English)
- A warning when the odometer entered is far from the expected one
- Yearly mileage limit for leasing or insurance

## Not selected for now

- Receipt or pump photo to refueling
- Trip suggestions from location history
- Smart home sensors, OBD-II, Android Auto
- Live station prices: no official Polish source found
