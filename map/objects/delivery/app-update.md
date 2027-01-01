---
type: object
cluster: delivery
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/data/AppUpdates.kt
description: Private signed APK update channel (AppUpdates.kt + worker/src/updates.ts + release.yml)
---

# App Update (`AppUpdate` / `AppUpdates` / `updates.ts`)

Product "Private in-app APK update" checks and downloads signed release APKs through the authenticated Cloudflare Worker (`worker/src/updates.ts`) and verifies size and SHA-256 on-device (`AppUpdates.kt`) before handing off to Android's package installer.

## Why this shape

Clingy is privately distributed without Play Store. Routing update metadata and APK bytes through the Firebase-ID-token-authenticated Worker with strict version-code/SHA-256 verification and disabled redirects prevents tampered downloads while keeping operational cost at R$ 0.

## Shape

- Android client: `AppUpdate` (validates `version`, `code == major*1_000_000 + minor*10_000 + patch*100`, `size`, `sha256` via streaming `copyVerified`), `AppUpdates` (release-only when `SYNC_WORKER_URL` is `https://` and `!BuildConfig.DEBUG`), `AppUpdateSection.kt` UI.
- Worker endpoint: `appUpdate` in `worker/src/updates.ts` served behind Firebase ID token verification in `worker/src/index.ts`.
- Release CI: `.github/workflows/release.yml` builds and signs APKs.

Citations: `app/src/main/java/app/clingy/data/AppUpdates.kt:21-46`, `app/src/main/java/app/clingy/AppUpdateSection.kt:1`, `worker/src/updates.ts:18`, `worker/src/index.ts:44`

## Connected to

- **owns:** `AppUpdate` manifest validation, verified APK stream
- **owned-by:** Release channel (`worker/src/updates.ts`, `.github/workflows/release.yml`)
- **joins:** [Home space](../relationship/home-space.md) (reuses Firebase ID token + `shared/access` allowlist)
- **looks-like-but-is-not:** `PushRelayClient` (shares the same Cloudflare Worker host, but serves APK updates rather than FCM pings)

## If you change this

- **Hits:** `AppUpdates.kt`, `AppUpdateSection.kt`, `worker/src/updates.ts`, `worker/test/worker.test.mjs`, `UpdatePackageTest.kt`, `.github/workflows/release.yml`
- **Does not hit:** `firestore.rules`, `Agenda.kt`, or Glance widgets

## Surfaces

| Surface | Role |
|---|---|
| `SettingsScreen` / `AppUpdateSection` | checks for updates and initiates Android-confirmed install |
| `worker/src/updates.ts` | serves authenticated update metadata/binary |
| `.github/workflows/release.yml` | produces signed release artifacts |

## See

- Source: [AppUpdates.kt](../../../app/src/main/java/app/clingy/data/AppUpdates.kt), [updates.ts](../../../worker/src/updates.ts)
- Docs: [worker/README.md](../../../worker/README.md)
