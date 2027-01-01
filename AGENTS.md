# clingy • Agent Guide

Android couple-agenda app (Kotlin, Jetpack Compose, Glance, Firebase, Cloudflare Worker). Operational cost R$ 0, two identities, English domain names and default string resources, zero PII (names, UIDs, personal dates, tokens) in code or logs.

## Docs (read on demand)
- System map (edit graph, nouns, processes, change-impact): [map/AGENTS.md](map/AGENTS.md)
- Requirements & scope: `docs/PRODUCT.md`, acceptance criteria: `docs/DELIVERY.md`
- Sync, data model, permissions: `docs/ARCHITECTURE.md`
- UI, typography, art, widgets: `DESIGN.md` and matching image in `references/`
- Discuss stack, scope, cost, or privacy changes with the owner before editing.

## Commands
- Targeted JVM test: `./gradlew testDebugUnitTest --tests "app.clingy.AgendaModelTest"`
- Fast loop (JVM tests + Detekt + Worker): `./scripts/check.sh --fast`
- Full verification (fast + Roborazzi verify + Lint + Debug APK + Firestore rules): `./scripts/check.sh`
- Record screenshot baselines: `./gradlew recordRoborazziDebug --tests "app.clingy.ScreenshotTest"`
- Verify screenshots: `./gradlew verifyRoborazziDebug --tests "app.clingy.ScreenshotTest"`
- Build debug APK: `./gradlew assembleDebug`
- Instrumented tests (device required): `./gradlew connectedDebugAndroidTest`

## Repo Map
- Pure Kotlin domain (zero Android/Firebase/Compose imports):
  - `app/src/main/java/app/clingy/schedule/` — `Agenda`, `Draft`, `Entry`, `Recurrence`, `CalendarMonth`, `Sync`
  - `app/src/main/java/app/clingy/relationship/` — `HomeSpace`, `CoupleNames`, days-together rules
  - `app/src/main/java/app/clingy/notifications/` — reminder offsets & scheduling rules
- ViewModel & Compose UI: `app/src/main/java/app/clingy/` (`AgendaModel.kt`, `MainActivity.kt`, `Today.kt`, `CalendarScreen.kt`, `UsScreen.kt`, `ActivityEditor.kt`, `SettingsScreen.kt`, `DateTimePickers.kt`)
- Duo illustration & motion: `app/src/main/java/app/clingy/DuoScene.kt` (`DuoPalette` + textured blink)
- Data & sync layer: `app/src/main/java/app/clingy/data/` (gateways, mappers, FCM, WorkManager, widget store)
- Glance widgets: `app/src/main/java/app/clingy/widget/` (`TodayWidget`, `UsWidget`)
- Firestore rules & emulator suite: `firestore.rules`, `firebase-tests/firestore.rules.test.mjs`
- Push relay Worker: `worker/src/`, `worker/test/worker.test.mjs`
- Static guardrails & snapshots: `detekt.yml`, `app/src/test/snapshots/`

## Non-Negotiable Invariants
1. **Pure domain boundaries**: `schedule`, `relationship`, `companions`, and `notifications` import only `kotlin.*`, `java.*`, and acyclic domain packages. Views never import Firebase (`ArchitectureTest.kt` enforces both).
2. **Couple timezone**: All day rollovers, "today" calculations, and date rules use `Clock` + `home.zoneId`. `detektDebug` bans 0-arg `LocalDate.now()` and `LocalDateTime.now()`.
3. **Exhaustive screen states**: `TodayState` and `CalendarState` are `sealed interface`s (`Loading`, `OfflineNoCache`, `Empty`, `Error`, `Content`) consumed via exhaustive `when` blocks.
4. **Character art fidelity**: `hug_duo.png` and `sofa_whiskers.xml` preserve all 4 cat whiskers and mouthless expression. `DuoScene` draws overlays using `DuoPalette` tokens sampled from `hug_duo.png`.
5. **Privacy & fixtures**: Fixtures live only in `debug/` or `test/`. Never log activity titles, tokens, or personal payloads. Never point CI at production Firebase.

## Execution Rule
Work in small vertical slices. After every slice, run targeted JVM tests (`./gradlew testDebugUnitTest --tests "..."`) before moving on. Before claiming done, run `./scripts/check.sh` and report exact commands run vs. skipped/pending.
