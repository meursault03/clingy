---
type: process
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
description: Local/CI verification gate (JVM, Detekt, Roborazzi, Lint, Firestore rules, Worker) and signed APK release
consumes: [../objects/delivery/app-update.md, ../objects/companions/duo-scene.md]
produces: [../objects/delivery/app-update.md]
---

# verify-and-release

Runs the repo's layered verification gates locally or in CI and produces signed private-distribution APKs served through the Worker update channel.

## Input → Movement → Output

Takes workspace changes across `app/`, `firestore.rules`, and `worker/`. Runs fast checks (JVM unit tests, `ArchitectureTest`, `detektDebug`, Worker tests), full checks (Roborazzi screenshot diff, Android Lint, Debug APK, isolated Firestore emulator rules suite), and on release tags builds signed APKs via `.github/workflows/release.yml`. Outputs verified build artifacts and check status without touching production Firebase.

## Why this shape

`ArchitectureTest` and `detektDebug` catch pure-domain boundary leaks and 0-arg `LocalDate.now()` bugs in seconds, while isolated Firestore emulator tests and Roborazzi snapshots lock down security rules and Duo character fidelity before any device install.

## Steps

1. Fast loop: `./scripts/check.sh --fast` runs `./gradlew testDebugUnitTest detektDebug` (including `ArchitectureTest.kt:7`) and `node --test worker/test/worker.test.mjs` (`scripts/check.sh:28-32`).
2. Full local gate: `./scripts/check.sh` adds `./gradlew verifyRoborazziDebug lintDebug assembleDebug` and `firebase emulators:exec --project demo-clingy --only firestore "node --test firebase-tests/firestore.rules.test.mjs"` (`scripts/check.sh:39-46`).
3. Map integrity check: `python3 -I map/_tools/links.py` verifies all relative links in `map/`.
4. CI runs `.github/workflows/android.yml` on pushes/PRs and `.github/workflows/release.yml` for signed release APKs consumed by [App update](../objects/delivery/app-update.md).
5. Production rules deploy (manual, authorized only): `firebase deploy --only firestore:rules`.

## If you change this

- **Hits:** `scripts/check.sh`, `detekt.yml`, `.github/workflows/android.yml`, `.github/workflows/release.yml`, `app/src/test/snapshots/`
- **Does not hit:** Runtime app logic unless a guardrail rule or build flag changes

## Surfaces

| Surface | Role |
|---|---|
| `scripts/check.sh` | canonical local verification entrypoint |
| `.github/workflows/{android,release}.yml` | CI verification and signed release build |
| `firebase-tests/` & `worker/test/` | isolated rules and relay suites |

## See

- Objects: [App update](../objects/delivery/app-update.md), [Duo scene](../objects/companions/duo-scene.md)
- Source: [check.sh](../../scripts/check.sh), [android.yml](../../.github/workflows/android.yml), [release.yml](../../.github/workflows/release.yml)
