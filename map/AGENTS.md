# Clingy System Map

Edit-graph catalog for the `clingy` repository (Android app, Firestore rules, Cloudflare Worker). Code and `docs/` remain the source of truth; this map cites them.

## Where things live

| Path | What it holds |
|---|---|
| [CONTEXT.md](CONTEXT.md) | How to walk the map, universes (`live` / `leftover` / `ghost`), and maintenance commands |
| [objects/CONTEXT.md](objects/CONTEXT.md) | Noun shelves (`schedule`, `relationship`, `delivery`, `companions`) |
| [processes/_index.md](processes/_index.md) | Generated index of verified runtime and release movements |
| [effects/CONTEXT.md](effects/CONTEXT.md) | Change-impact index ("touching X -> open Y") |
| [_meta/schema.md](_meta/schema.md) | Closed node types, frontmatter fields, and slug rules |
| `_templates/` | Blank `object.md` and `process.md` cards |
| `_tools/` | `index.py` (rebuilds `_index.md`) and `links.py` (verifies links) |

## Name collisions (product vs. code)

| Product term | Code / Firestore name |
|---|---|
| Activity | `Entry` / `Draft` (`schedule/Agenda.kt`) and `activities/{activityId}` |
| Occurrence | `Occurrence` (`schedule/Recurrence.kt`) + `activities/{id}/exceptions/{originalDate}` |
| Couple space | `HomeSpace` (`relationship/Relationship.kt`) and `shared/home` |
| Partner / Together | `Participant` (`FIRST`, `SECOND`, `BOTH`) mapped via `MemberDirectory` |
| Duo illustration | `DuoScene` (`DuoScene.kt`) — **live**; `companions/` package — **ghost** (M4) |
| Pets / Wardrobe / Gestures | `pets/{uid}`, `gestures/{id}` — **ghost** (M4 spec only, not wired) |

## Route by task

| If you need to... | Open |
|---|---|
| Understand a domain type or storage doc | [objects/CONTEXT.md](objects/CONTEXT.md) |
| Trace a cross-layer runtime flow | [processes/_index.md](processes/_index.md) |
| Check what breaks before editing X | [effects/CONTEXT.md](effects/CONTEXT.md) |
| Read project invariants or run commands | [../AGENTS.md](../AGENTS.md) |
