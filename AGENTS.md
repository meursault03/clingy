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
- Instrumented tests (emulator/device required): `./gradlew connectedDebugAndroidTest`

## Emulator & ADB (`Pixel_10_Pro`)
- **AVD**: `Pixel_10_Pro` (`android-37.1`, `google_apis_playstore_ps16k`, `x86_64`, `/dev/kvm` available).
- **Use SDK `adb`**: `/usr/bin/adb` precedes `$ANDROID_HOME/platform-tools` in `$PATH`. Always call `$ANDROID_HOME/platform-tools/adb` (version-matched with SDK tools).
- **Run outside the sandbox**: `adb` and `emulator` need host `tcp:5037`; inside the sandbox `adb` fails with `smartsocket ... Address already in use`.
- **Stale locks**: If `pgrep -f qemu-system` is empty and `~/.android/avd/Pixel_10_Pro.avd/*.lock` exists, remove those stale locks before booting.
- **Headless boot (Wayland-safe)** (`DISPLAY` may be unset):
  ```bash
  "$ANDROID_HOME/emulator/emulator" -avd Pixel_10_Pro -no-window -no-audio -no-boot-anim -no-snapshot-save
  ```
  Launch as a background daemon, then wait for boot:
  ```bash
  "$ANDROID_HOME/platform-tools/adb" wait-for-device shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done'
  ```
- **Visual/windowed mode**: Set `QT_QPA_PLATFORM=xcb` if the emulator window fails on Wayland. Prefer Roborazzi JVM tests for routine UI checks.
- **AVD/SDK CLI**: `sdkmanager`/`avdmanager` live in `$ANDROID_HOME/cmdline-tools/latest/bin` (not on `$PATH`).

## Repo Map
- Pure Kotlin domain (zero Android/Firebase/Compose imports):
  - `app/src/main/java/app/clingy/schedule/` — `Agenda`, `Draft`, `Entry`, `Recurrence`, `CalendarMonth`, `Sync`
  - `app/src/main/java/app/clingy/relationship/` — `HomeSpace`, `CoupleNames`, days-together rules
  - `app/src/main/java/app/clingy/notifications/` — `Notifications`, `AgendaNotice` (reminder & alert rules)
  - `app/src/main/java/app/clingy/companions/` — `Gestures` (RF09 synced gestures)
- ViewModel & Compose UI: `app/src/main/java/app/clingy/` (`AgendaModel.kt`, `MainActivity.kt`, `Today.kt`, `CalendarScreen.kt`, `UsScreen.kt`, `ActivityEditor.kt`, `SettingsScreen.kt`, `DateTimePickers.kt`, `InteractionPresentation.kt`, `ThemePreference.kt`, `AppUpdateSection.kt`, `ClingyMotion.kt`)
- Duo illustration & motion: `app/src/main/java/app/clingy/DuoScene.kt` (`DuoPalette` + textured blink)
- Data & sync layer: `app/src/main/java/app/clingy/data/` (gateways, mappers, FCM, WorkManager, `ReminderReceiver`, `ReminderScheduler`, `AppUpdates`, `WidgetSnapshotStore`)
- Glance widgets: `app/src/main/java/app/clingy/widget/` (`TodayWidget`, `UsWidget`, `WidgetCommon`)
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
