<!-- SPECKIT START -->
For additional context about technologies to be used, project structure,
shell commands, and other important information, read the current plan:
specs/018-cli/plan.md
<!-- SPECKIT END -->

## Source of truth

Stable project context lives in the **living docs** — read these for technologies, structure, behavior, and design:

- [docs/ReferenceGuide.md](docs/ReferenceGuide.md) — end-user feature behavior & syntax (what you write)
- [docs/Architecture.md](docs/Architecture.md) — runtime/compiler design (how it works); the source of truth for runtime/compiler decisions
- [.specify/memory/constitution.md](.specify/memory/constitution.md) — governance, principles, out-of-scope discipline

`specs/**` holds **planning artifacts** (spec / plan / research / data-model / contracts / tasks) — transient inputs while a feature is in flight. The speckit block above points at the *current* in-flight plan only. Do **not** rely on `specs/**` for stable context; it is not maintained after a feature ships.

**When a feature ships**, move its `specs/<feature>/` directory into `specs/archive/`. The archive is **local-only** (`/specs/archive/` is gitignored) — kept for traceability, not committed. The living docs (`ReferenceGuide.md`, `Architecture.md`) are the durable record.
