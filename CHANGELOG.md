# Changelog

All notable changes to this project are documented in this file.
Versioning follows [Semantic Versioning 2.0.0](https://semver.org/):
- `0.x.y` — alpha / pre-release development (`0.x.0` for milestones/features, `0.x.y` for fixes).
- `1.0.0` — first stable release.
- Android `versionCode` is derived monotonically as `major * 1_000_000 + minor * 10_000 + patch * 100`.

## [0.1.0] - 2026-12-29
### Added
- Shared activity lifecycle (RF02–RF03): create, edit, complete, reopen, and cancelable soft-delete for Today and Anytime.
- Optimistic revision tracking, offline persistent cache, and conflict resolution without silent data loss (stale revision and concurrent delete).
- Firebase Auth (Google) and Firestore adapter (`app.clingy.data`) with default-deny Firestore Rules and isolated emulator tests.
- Debug demo fallback when Firebase is unconfigured; release build stays unavailable without fake data.
