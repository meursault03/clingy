---
type: object
cluster: companions
universe: live
status: verified
verified_date: 2027-01-01
verified_commit: 1919779
entity: app/src/main/java/app/clingy/DuoScene.kt
description: DuoScene composable, DuoPalette tokens, ClingyMotion springs, and hug/sofa art assets
---

# Duo Scene (`DuoScene` / `DuoPalette` / `ClingyMotion`)

Product "Couple duo illustration" is rendered by `DuoScene` using `DuoPalette` color tokens sampled from `hug_duo.png` and spring motion tokens from `ClingyMotion`.

## Why this shape

Sampling overlay colors directly from `hug_duo.png` in `DuoPalette` keeps textured blink overlays seamless against the painted fur grain. Preserving all four cat whiskers and the mouthless expression is a non-negotiable visual invariant checked by Roborazzi screenshot tests.

## Shape

- `DuoPalette` and `DuoScene` in `app/src/main/java/app/clingy/DuoScene.kt`; `ClingySprings` in `ClingyMotion.kt`.
- Source art & references: `assets/hug.png`, `assets/sofa.png`, `assets/duo/` motion preview, `references/original.png`, `references/poses.png`, `references/figma/`.
- Visual regression lock: `app/src/test/snapshots/app.clingy.ScreenshotTest.duoScene_{idle,blink}.png`.

Citations: `app/src/main/java/app/clingy/DuoScene.kt:51-105`, `app/src/main/java/app/clingy/ClingyMotion.kt:16`, `app/src/test/java/app/clingy/ScreenshotTest.kt:1`

## Connected to

- **owns:** `DuoPalette`, textured blink overlay, `ClingySprings`
- **owned-by:** Compose UI (`UsScreen.kt`, `Today.kt`)
- **joins:** [Home space](../relationship/home-space.md) (displayed alongside days-together counter on `UsScreen`)
- **looks-like-but-is-not:** [Pets and gestures](pets-and-gestures.md) (M4 **ghost** spec for customizable outfits and synced gestures; `DuoScene` is the live static+blink illustration)

## If you change this

- **Hits:** `DuoScene.kt`, `UsScreen.kt`, `ScreenshotTest.kt`, `app/src/test/snapshots/` (requires re-recording Roborazzi baselines if intentional)
- **Does not hit:** Pure domain (`schedule/`, `relationship/`, `notifications/`), `firestore.rules`, or `worker/`

## Surfaces

| Surface | Role |
|---|---|
| `UsScreen` / `Today` | renders `DuoScene` |
| `ScreenshotTest` (Roborazzi) | verifies idle and blink frames against snapshots |
| `assets/duo/index.html` | standalone browser motion preview |

## See

- Source: [DuoScene.kt](../../../app/src/main/java/app/clingy/DuoScene.kt), [ClingyMotion.kt](../../../app/src/main/java/app/clingy/ClingyMotion.kt)
- Design spec: [DESIGN.md](../../../DESIGN.md)
