# Clingy System Map — Walking Rules

Walk from [AGENTS.md](AGENTS.md) in at most two hops. Never slurp all of `objects/` in one turn.

## Universes

| Universe | Meaning | Rule |
|---|---|---|
| `live` | Implemented and active on `main` | Implement and cite against these |
| `leftover` | Legacy artifact kept for history (`_archive/START.md`) | Do not treat as active spec |
| `ghost` | Specified in docs for M4 (`companions/`, `pets/{uid}`, `gestures/{id}`, Wardrobe, Pets widget), not wired in code | Do **not** implement against these without explicit M4 scope |

## Source of truth

- Code, `firestore.rules`, and `worker/src/` win over docs or cards if they disagree.
- Every `status: verified` card records `verified_date` and `verified_commit`.
- Generated `_index.md` files are rebuilt, never hand-edited.

## Maintenance commands

Run from the repository root:

```bash
python3 -I map/_tools/index.py objects/schedule objects/relationship objects/delivery objects/companions processes
python3 -I map/_tools/links.py
```
