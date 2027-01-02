# Changelog

All notable changes to this project are documented in this file.
Versioning follows [Semantic Versioning 2.0.0](https://semver.org/):
- `0.x.y` — alpha / pre-release development (`0.x.0` for milestones/features, `0.x.y` for fixes).
- `1.0.0` — first stable release.
- Android `versionCode` is derived monotonically as `major * 1_000_000 + minor * 10_000 + patch * 100`.

## [0.4.3] - 2027-01-02
- Fixed push notifications, activity reminders, and daily summary appearing generic (`"clingy"` / `"Open clingy to see details"`) on unlocked devices when `Hide details on lock screen` is enabled; lock-screen redaction now applies strictly to `publicVersion` via `VISIBILITY_PRIVATE`.
- Removed generic `"Tap to open clingy"` body text from unlocked affection and agenda-change push notifications, pairing concise titles with `BigTextStyle` messages and partner-aware fallbacks.

## [0.4.2] - 2027-01-01
- **Widgets & background reliability**: atomic optimistic toggles with targeted per-item rollback (including `TimeoutCancellationException` handling), selective widget invalidation via render fingerprints (`TodayWidget`-only on task toggles), offline timestamp preservation, >7-day offline recurring re-expansion, couple-timezone midnight rollover alarm, coalesced incoming FCM sync queue, synchronous FCM `eventId` persistence, boot receiver auth gating, and battery-friendly periodic reconciliation (60m with relay / 30m local).
- **Sync, lifecycle & performance**: `sessionMutex`-guarded conflated snapshot publisher (80ms coalescing), `activitiesLoaded` guard before startup alarm reconciliation, `activityReminders` pruning to avoid the 200-key limit, atomic `AgendaModel` state updates, consolidated DataStore reads (bootstrap 7→1, reminders 3→1), hoisted `DateTimeFormatter`s, reused `DuoScene` `Path`s, external intent extra consumption, and `ON_RESUME` notification permission refresh.
- **Worker relay**: `createIsolateDedupeStore` + `unmarkDedupe` on retryable 502 failures so client retries are not dropped as deduplicated.
- **Notifications & moments**: centralized `InteractionPresentation` with 3 deterministic copy variations per `GestureKind` (keyed by `eventId`), task-aware `CHEER` routing to `Today`, `VISIBILITY_PRIVATE` + redacted `publicVersion` on hidden agenda change notices, daily summary double-fire guard, `Recent moments` feed on `Us`, and subtle unread badge on the `Us` tab.

## [0.4.1] - 2027-01-01
- Fixed Today widget list item IDs and improved pet reaction playback, including recovery after interruptions and feedback for sent gestures.
- Improved partner affection alerts by verifying gesture events against Firestore and honoring notification preferences and deduplication.
- Hardened the push relay and update endpoints, including HTTPS-only relay configuration, request limits, security headers and bounded caches. Added tests for widget snapshots, companion reactions, relay configuration and Worker behavior.

## [0.4.0] - 2027-01-01
- **RF09 Synced interactions**: pure domain `app.clingy.companions` (`Gestures.kt`), **Hug**, **Poke**, **Surprise**, and **Goodnight** on `Us`, **Cheer** on completed tasks in `Today` / `Calendar`, sleeping pose until 07:00 in the couple timezone (preserving 4 cat whiskers and mouthless cat), reduced-motion textual confirmation, immutable create-only `gestures/{id}` Firestore rules + emulator test, silent `"gesture"` Cloudflare Worker relay, DataStore `seen_gesture_ids` no-replay deduplication, and unhidden `Affection moments` notification toggle.
- **Today widget fix & redesign**: `SizeMode.Exact`, scrollable Glance `LazyColumn` with deterministic FNV-1a IDs, non-nested click targets, 48dp vector checkboxes, optimistic local completion with rollback on failure, quick `+` New Activity deep link, open-count / `All done` badge, and `hug_duo` empty state. Added `.appWidgetBackground()` and non-nested refresh click to `UsWidget`.
- **ICM System Map**: added `map/` edit-graph catalog, object/process cards, change-impact index, `_tools/{index,links}.py`, archived legacy `START.md`, and added `CLAUDE.md` / `GEMINI.md` root pointers.

## [0.3.1] - 2026-12-31
- Browse days from Today, pick a date and create daily routines with independent checkboxes.
- Restrict individual task changes to the assignee in the app, widget and Firestore rules. Both partners can still change shared tasks.
- Refine eyelids, reduce calendar work and fix completion undo after revision changes.
- Check for signed releases through the authenticated Worker. Android asks for confirmation before installation.

## [0.3.0] - 2026-12-29
### Added
- Pure Kotlin recurrence domain (`app.clingy.schedule.Recurrence.kt`): daily, multi-weekday weekly, monthly, and yearly rules with positive intervals and optional inclusive `until` dates, bounded-window expansion (no unbounded occurrence generation), Jan 31 / Feb 29 skip rules, overnight recurring spans, independent occurrence completion/editing/moving/skipping, and atomic "this and following" series split with exception migration.
- Pure Kotlin notifications domain (`app.clingy.notifications.Notifications.kt`): independent per-participant notification preferences, personal per-activity reminders, bounded alarm planning, key diffing/cancellation, and daily summary trigger calculation in the couple timezone.
- Android reminder scheduler (`ReminderScheduler`, `ReminderReceiver`): `AlarmManager.setAndAllowWhileIdle` (zero exact-alarm permissions), `POST_NOTIFICATIONS` graceful denial handling, `VISIBILITY_PRIVATE` lock-screen privacy, deduplication after retries/reconnects, cancellation on edit/delete/complete/sign-out, and rescheduling on boot, app update, time change, and timezone change.
- Firestore Rules updated for additive optional `repeat` on `activities/{id}`, `activities/{id}/exceptions/{originalDate}` subcollection + `collectionGroup("exceptions")` read, and owner-only notification preference fields on `preferences/{uid}`. Preserves 100% backward compatibility with 0.2.0 documents. Isolated emulator suite: **9/9 pass**.
- Local OFL typography bundled in `app/src/main/res/font/`: **Bricolage Grotesque** (Bold/ExtraBold) for display/headings and **DM Sans** (Regular/Medium/SemiBold/Bold) for body/UI, with SIL OFL 1.1 notices in `THIRD_PARTY_LICENSES.md`.
- Reusable Compose Material 3 `ClingyDatePickerDialog` and `ClingyTimePickerDialog` with explicit UTC-midnight conversion so dates never shift in negative-UTC timezones.
- Verification & DX harness: `./scripts/check.sh` (`--fast` and full), Detekt 2 (`detekt.yml`) banning 0-arg `LocalDate.now()`/`LocalDateTime.now()`, exhaustive sealed `TodayState`/`CalendarState` (`Loading`, `OfflineNoCache`, `Empty`, `Error`, `Content`), JVM Compose `ActivityEditorTest`, `ConflictDialogTest`, `ThemePreferenceTest`, `ReminderPrivacyTest`, instrumented `RecoveryTest` (process-death recovery), Roborazzi `ScreenshotTest` (11 baselines in `app/src/test/snapshots/`, including `xhdpi`/`xxhdpi`/`xxxhdpi` dark-mode cat-ear registration and `320dp` at 200% font scale), and `DuoPalette` constants sampled from `hug_duo.png`.
- Appearance theme selector (**System / Light / Dark**) persisted locally in `ThemePreference` and styled with the Honey/cream pill tokens in Settings.
- Occurrence-aware `ConflictDialog` preserving user drafts (`Edit as new` when the original scope is no longer available), displaying localized participant/frequency summaries, and highlighting destructive `Delete` retries in error color.

### Changed
- **Today & Calendar**: Unified filtered projection (`All` / self / partner preserving `Together`), open-before-completed ordering (both app and Today widget) so completed items never obscure the next open item, distinct loading/empty/offline-without-cache/load-error states, preserved Calendar date & navigation context, Figma `03 /` alignment (borderless Honey `Together` card, centered filter pill indicator, readable frequency labels, overnight `Ends EEE, HH:mm` subtitle, `1920:819` pixel-locked `SofaScene` ear/whisker registration across densities, bottom-nav spacing at 200% font scale), and vector checkmark scaling cleanly at 200% font scale.
- **ActivityEditor**: Progressive disclosure for optional Time, End, End date (with quick `Next day` helper), Repeat (singular/plural interval units and tonal circular `−`/`+` steppers), and personal Reminder; keyboard-safe sticky bottom `Save`; inline validation; in-flight `saving` guard; immediate undoable non-recurring delete; Material 3 `ModalBottomSheet` 3-option scope prompt (`Just this one`, `This and following`, `Entire series`) for recurring edits/deletes.
- **Us screen (Option A)**: Hero Honey counter + `DuoScene` with couple names inside the card; tap counter opens Material 3 date picker directly. Lower list streamlined to **Notifications & reminders** and **Sync status / Refresh**; full Settings accessible from the top-right gear (with pinned header/close button).
- **Settings screen**: Added **Theme** (`System`/`Light`/`Dark`) and **Notifications & reminders** sections with API 33+ permission prompt, independent RF06 switches (with `Affection` temporarily hidden until M4), `FlowRow` default reminder chips, daily summary time picker, lock-screen redaction (applied to both private and public notification payloads), and honest inexact-timing note. Allows saving your name even when partner name is blank.
- **DuoScene motion & fur continuity**: Removed continuous `withFrameNanos` loop and whole-image squeezing, floating, and rocking. Replaced with event-driven irregular blinking (`delay`-based independent cat/dog coroutines, zero frame ticks during static pauses), lifecycle suspension, reduced-motion support, restrained hug reaction with clean interruption/recovery, and grain-matched textured eyelid patches sampled directly from `hug_duo.png` (fixing warm ivory dog blink tone `#FBE4C5` and charcoal cat `#1C1815`).
- **Sync & data integrity**: Couple-timezone (`home.zoneId`) rollover in `AgendaModel` and `FirebaseAgendaGateway`, optimistic offline `shared/home` writes with `homeSaveError` surfacing, DataStore-backed pending conflict actions for offline process-death recovery, verified server-backed FCM change notices (`AgendaNotice`), and Firestore rules hardening (strict `HH:mm` validation, non-destructive `preferences/{uid}` updates, and mixed-version 0.2.0/0.3.0 guard preserving `repeat` on recurring activities).
- **Visual polish**: Status/navigation bar icon contrast dynamically matches light/dark theme via `WindowCompat.getInsetsController`.

## [0.2.0] - 2026-12-29
### Added
- Pure Kotlin `relationship` domain (`HomeSpace`, `CoupleNames`, `daysTogether` with start day = 0 in couple time zone, future-date rejection, display name validation and first-name extraction).
- Pure Kotlin `CalendarMonth` projection (`buildMonthGrid` with locale-aware first day of week, overnight multi-day dots, and `AgendaFilter` keeping Together entries visible).
- Jetpack Glance widgets: **Today** (compact next item and expanded list with direct completion toggle) and **Us** (compact counter and expanded Honey card with names and static `hug_duo` art), minimal session snapshot via DataStore, `Refresh` action, stale/offline timestamp caption, and signed-out cleanup.
- ADR 03 remote sync pipeline: `ClingyMessagingService`, `WidgetSnapshotStore` durable pending push queue and deduplication, `PushRelayClient`, WorkManager periodic reconciliation (`WidgetReconcileWorker`), `PushNotifyWorker`, `SyncBootReceiver`, and Cloudflare Worker Free relay (`worker/`) with unit tests.
- Real synced couple display names seeded from Google Auth profile on first login (removing generic debug string overrides `Sam`/`Alex`), full **Settings** screen (names, relationship date, time zone, privacy-safe M2 sync diagnostics, sign-out warning), navigable **Calendar** screen, **Us** screen with interactive `DuoScene` (Codex-aligned blink cadence, breathing, one-shot hug, reduced-motion support), and `hug.png`-based adaptive launcher icon.
- Firestore Rules updated for `shared/home` (`sinceDate`, `zoneId`, `names`, `updatedAt`) and owner-only `preferences/{uid}` (`fcmToken`, `fcmUpdatedAt`) with isolated emulator tests (7/7).
- M2 S23 ↔ A36 measurement protocol in `docs/M2_MEASUREMENT_PROTOCOL.md`.

## [0.1.0] - 2026-12-29
### Added
- Shared activity lifecycle (RF02–RF03): create, edit, complete, reopen, and cancelable soft-delete for Today and Anytime.
- Optimistic revision tracking, offline persistent cache, and conflict resolution without silent data loss (stale revision and concurrent delete).
- Firebase Auth (Google) and Firestore adapter (`app.clingy.data`) with default-deny Firestore Rules and isolated emulator tests.
- Debug demo fallback when Firebase is unconfigured; release build stays unavailable without fake data.
