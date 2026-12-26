# Android app

Kotlin and Jetpack Compose, minSdk 29. It works fully offline: all data is on the phone, and
changes are sent when there is a connection.

| Where | What |
|---|---|
| `core/` | Records, reports and formats. Ports of `internal/car`, tested against `testdata/reports` |
| `data/` | The database, sync, HTTP and sign-in |
| `ui/` | Screens. `Fields.kt` defines every form; `Tokens.kt` is generated from `design/tokens.json` |
| `Outside.kt` | Notifications and the home-screen widget |

People enter their server's address when they sign in, or follow "Connect this phone" in its settings.

`make android` builds a debug app, which can use a server on the computer: in the emulator
`http://10.0.2.2:8088` is the server started with `make dev-server`. `make android-test` runs
the tests and lint.

The release app is signed with the key in `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`, or in `keystore.properties`. Keep that key:
phones only accept updates signed with the same one.

The typeface is [Overpass](https://github.com/RedHatOfficial/Overpass), SIL Open Font License 1.1.
