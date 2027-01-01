# System Map Schema

Closed node types and frontmatter rules for `map/`.

## Naming

- File names: `kebab-case.md` (e.g. `home-space.md`, `sync-and-conflict.md`).
- Generated indexes: `_index.md` in every cluster folder and `processes/`.
- Relative links only; `python3 -I map/_tools/links.py` must report 0 broken links.

## Node types

### `object` (`map/objects/<cluster>/<slug>.md`)
Required frontmatter:
- `type: object`
- `cluster`: `schedule` | `relationship` | `delivery` | `companions`
- `universe`: `live` | `leftover` | `ghost`
- `status`: `stub` | `verified` | `stale`
- `entity`: repo-relative path to primary owning file (or spec file if `ghost`)
- `description`: one-line summary for `_index.md`
- `verified_date` and `verified_commit` (required when `status: verified`)

### `process` (`map/processes/<slug>.md`)
Required frontmatter:
- `type: process`
- `status`: `stub` | `verified` | `stale`
- `description`: one-line summary for `_index.md`
- `consumes`: list of relative `.md` links to object cards
- `produces`: list of relative `.md` links to object cards
- `verified_date` and `verified_commit` (required when `status: verified`)
