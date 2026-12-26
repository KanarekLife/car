# Releases

One version for the server, the web app and the Android app.

1. Commits on `main` follow Conventional Commits. `feat` raises the minor version, `fix` the patch.
2. release-please keeps a release pull request open with the next version and changelog.
3. Merging it tags `vX.Y.Z`, pushes the signed image `ghcr.io/kanareklife/car:X.Y.Z`
   and attaches the signed `car-X.Y.Z.apk` to the GitHub Release.
4. Servers can now move to the new image.

`/android` on the server always leads to the newest app. Installed apps look at `update.json` of the
newest release once a day and update themselves while they aren't in use. The first time, allow it in
the app's settings. Android accepts only updates signed with the same key.

## Set up once

Repository secrets:

| Secret | What |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | The signing key: `base64 -w0 release.jks`. Back it up: without it phones can't update |
| `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD` | Its passwords and alias |
| `RELEASE_PLEASE_TOKEN` | Optional. A token with contents and pull request access, so that CI runs on the release pull request |

A key is made with
`keytool -genkeypair -keystore release.jks -alias car -keyalg RSA -keysize 4096 -validity 10000`.

## Server

The container needs PostgreSQL (tested with 18) and the variables in `.env.example`; it keeps
nothing on disk except temporary files in `/tmp`. It migrates the database when it starts.
`/healthz` tells that it runs, `/readyz` that it reaches the database. `/mcp`, `/.well-known/` and
`/oauth/` must reach it without a proxy's own sign-in in front.

The OIDC client is public with PKCE. Redirect addresses: `PUBLIC_URL/oauth/callback` for the app,
and the callback of each MCP client, such as `https://claude.ai/api/mcp/auth_callback`.
