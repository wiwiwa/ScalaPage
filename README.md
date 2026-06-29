# ScalaPage

**Code-is-template web UI in Scala 3.** A `.scala` file *is* a reactive page: write HTML tags and Scala logic together, assign state, and the DOM updates. No template strings, no separate template language, no class boilerplate — just Scala, compiled to JavaScript via Scala.js.

File-based routing, layouts, REST + SSE data loading, forms, i18n, scoped CSS — a complete reactive page framework, built around Scala 3.

```scala
// users.scala — the whole file is the page
div(cls = "card"):
  h2("Users")
  ul:
    for u <- users do li(u.name)
```

That's a complete page. `div` / `h2` / `ul` are tags, `for ... do` is plain Scala, and indentation groups children. No `class`, no `def render`, no imports, no header.

## Why ScalaPage

- **It's just Scala.** Tags are calls, children are `:` blocks, logic is Scala. Put pattern matching, comprehensions, and abstraction in your views — the compiler checks your Scala logic (comprehensions, pattern matching, types). 3rd-party web components pass through as literal elements.
- **File-based pages.** `users.scala` lives at the route it serves. Layouts, components, and 404s resolve by file path — no routing config.
- **Reactive by default.** Read state in the template, write it on events, the DOM updates.
- **Data, built in.** REST fetch and SSE streaming populate `$rest`; forms submit and redirect; all scope-tied and auto-cleaned on navigation.
- **Batteries included.** i18n with per-language fallback, reactive title chains, scoped CSS, role/lang guards.

## Getting Started

To run the development server for a project, run the `scalapage dev` command using the launcher script:

```bash
# From the repository root:
./launcher/scalapage dev [options]
```

### Options:
* `--root=DIR`: The project root directory containing pages and layouts (defaults to `.`).
* `--port=PORT`: The port to serve on (defaults to `8000`).
* `--api=URL`: A backend API URL to proxy requests to (optional).
* `--static=DIR`: An extra static-assets directory to serve (optional).

For example, to serve a project on port `8080` with a proxy to a backend API:
```bash
./launcher/scalapage dev --port=8080 --api=http://localhost:3000
```

Refer to the documentation for more details:
- [docs/ReferenceGuide.md](./docs/ReferenceGuide.md) — end-user guide: features, syntax, and CLI usage.
- [docs/Architecture.md](./docs/Architecture.md) — compiler and runtime design.

## License

MIT — see [LICENSE](./LICENSE).
