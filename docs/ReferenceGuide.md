# ScalaPage Reference Guide

> **Status: DRAFT.** The feature surface is mapped end-to-end (tag DSL, `js.Dynamic` scope, re-execute reactivity, components, `$rest`/SSE, attributes, lifecycle, layouts, CSS, forms, titles, i18n, routing, toolchain); implementation is pending. This document is the **end-user guide**: what you write and how the framework behaves. Implementation details live in [Architecture.md](./Architecture.md).

ScalaPage is a reactive page framework where **a template is a Scala 3 file whose body is the page** (code-is-template), compiled to JavaScript. A `.scala` file contains the tag tree directly, reads reactive state, and emits a virtual DOM tree.

## Mental Model

A ScalaPage template is a `.scala` file whose body **is** the tag tree — it starts directly with the content tags, no header. You write no `class`, no `def render`, and no imports. The framework wraps the body so bare tags resolve; the template reads state and emits nodes.

```scala
// users.scala — the file body is the template
div(cls = "card"):
  h2("Users")
  ul:
    for u <- users do li(u.name)
```

- You write only the tag tree — no class, no render method, no imports, no header. The file starts directly with a tag.
- Pages and components are fragments (they start with any tag); layouts wrap their page in `html:`.
- `:` blocks pass a child block to a tag; siblings at the same indent are collected as children in source order.
- `users` / `state` — read bare, write by assignment; the scope is a JS object (see § Scope & State).

---

## Tags

### Bare tags

A bare tag name emits the corresponding HTML element:

```scala
div(cls = "card")     // <div class="card">
li                      // <li></li> (leaf)
h1("Hello")             // <h1>Hello</h1>
```

- Attributes are **named args** in the first parentheses: `div(cls = "card", id = "main")`. Keyword attribute names (`class`, `type`, `for`, …) are backticked: `` `type` = "submit" ``, `` `for` = "name" ``; `cls` is accepted as an alias for `class`.
- Children go in a `:` block (indentation) or a trailing `(...)`.
- Any HTML element name works — there is no fixed list to import.

### Element vs component

| Call form | Resolves to |
|---|---|
| `div …`, `li …`, `h1 …` (HTML name) | literal HTML element |
| `MyTag …` (PascalCase) | component file lookup (`my-tag.scala`); if none, a literal element (`<my-tag>`) — so PascalCase also covers kebab custom elements |

### Name resolution

A tag name resolves as follows:

1. `name.scala` exists (current dir, then `/components/`) → rendered as a component (PascalCase `MyTag` → `my-tag.scala`)
2. otherwise → a literal element (a known HTML element, or a custom/unknown one)

Unknown names are **never an error** — they become literal elements, so 3rd-party web components and future HTML elements pass through verbatim.

### Attributes & children

- **Attributes are named args** in the first parentheses: `div(cls = "card", id = "main")`. They map to attributes at runtime (with `cls` aliased to `class`).
- **Keyword attribute names** (`class`, `type`, `for`, …) are backticked: `` `type` = "submit" ``, `` `for` = "name" ``.
- **Children** go in a `:` block (or a trailing `(...)`). Attributes (named args in parens) and children (the `:` block) occupy different positions, so they never mix in one call.
- String children are HTML-escaped; `raw(html)` emits unescaped HTML (trusted content only).

```scala
div(cls = "card", id = "main"):
  h2("Hello")
  raw("<!-- trusted comment -->")
```

### Siblings

Sibling tags at the same indentation are collected as children, in source order:

```scala
ul:
  li("a")
  li("b")
```

### Scoped CSS

Template-level `css"…"` / `scss"…"` / `sass"…"` **interpolators** (custom Scala string interpolators), scoped to the template by default: selectors get a stable per-template `data-scope`, `scss`/`sass` are preprocessed, and the CSS is injected once.

```scala
sass"""
  .card
    background: blue
    .title
      font-weight: bold
  @media (max-width: 600px)
    .card
      padding: 0
"""

div(cls = "card"):
  div(cls = "title"): "Hi"
```

- `css"…"` for plain CSS; `scss"…"` / `sass"…"` are preprocessed (nesting, variables, mixins).
- **Scoped by default**; global via the function form `css("…", scoped = false)`.

### Guard attributes (`$role`, `$lang`)

Conditional rendering by `$user.roles` / `$user.lang`.

> `$role` (space/comma-separated) renders the tag only for a matching `$user.roles` (OR logic); `$lang` renders only for a matching `$user.lang`.

---

## Scope & State

Every template reads and writes reactive state in a single **scope** — a JavaScript object (ScalaPage runs on Scala.js). State is dynamically typed, like JavaScript: read and write fields by name; a typo reads as `undefined` rather than failing at compile time.

```scala
div(count)          // read a scope value bare → renders it
div(user.name)      // nested REST field, also bare
```

- **Read** state bare: `count`, and nested fields like `user.name` / `user.address.city`.
- **Write** by assignment (`count = 5`) triggers a re-render (microtask-batched). Initial values and event handlers are covered in § Lifecycle and § Reactivity.
- **REST data merges in**: a `rest` response's fields become scope fields directly; `$rest` holds `{ status, data, loading, headers, error }`.
- Arithmetic and comparisons on scope values work directly (`count + 1`, `if count > 0`, `if role == "ADMIN"`).
- **Dynamic typing**: the scope mirrors a JS object. The `$` prefix is reserved for framework globals.
- **Conditionals on dynamic values**: equality works bare (`if role == "ADMIN"`); truthiness needs a boolean accessor (`if editable.toBool`).

---

## Reactivity

A write to scope state (`count = 5`) marks the scope dirty; a microtask re-runs the scope's render tree and patches the DOM (**re-execute**). `init` runs once per scope lifetime and is not re-run.

```scala
button(onclick = () => count = count + 1)(count)   // click increments; child renders the value
```

- **Event handlers** are Scala lambdas, attached as named args: `onclick = () => …` or `onclick = (e => …)`. Writes inside them (`count = count + 1`) resolve at runtime via the scope and trigger a re-render.
- **Forced refresh** — mutating a shared global directly (`$user.lang = "fr"`) bypasses the scope write; call `refreshPage()` to re-render (rare).
- Updates are microtask-batched; clean/disposed scopes are skipped.

---

## Lifecycle (`init`)

One-time setup per scope lifetime (route page, layout, component, form). `init` is a normal call in the body that **self-guards** via a framework flag on the scope — it runs its closure on the first render, then never again.

```scala
init {
  count = 0
  filter = "all"
}

div(count)   // render tree — reads state
```

- `init { … }` takes a closure of scope writes. The scope carries a transient `$init` flag (set on creation); `init` runs the closure only while `$init` is set, then clears it. Writes during `init` don't trigger a re-render (the first render is already underway).
- Use it for **local** default values and one-time setup. Read asynchronous data (`$rest`) directly in the render tree — don't copy it into a local in `init`, since `init` doesn't re-run when `$rest` loads.
- One per scope lifetime: when the scope is recreated (new route, new component instance), `$init` is set again and `init` re-runs; reused layouts/components keep their cleared flag and don't.

---

## Framework Globals

Framework globals (`$rest`, `$page`, `$user`, `$titles`, `$T`) plus scope-structure refs (`$scope`, `$parentScope`, `$routeChain`/`$routeIndex`):

- **`$rest`** — REST/SSE fetch result: `{ status, data, loading, headers, error }`. SSE streaming auto-upgrades on `text/event-stream`, with reconnection backoff and a scope-tied lifecycle.
- **`$page`** — `path`, `args`, `params`.
- **`$user`** — `name`, `roles`, `lang`, `loginUrl`, `setAuthHeader`, `logout()`.
- **`$titles`** — reactive title chain.
- **`$T`** — translation proxy.
- **`$scope`** — self-reference to the current scope, for computed/dynamic field access.
- **`$parentScope`** — the enclosing scope (layout/component parent).
- **`$routeChain` / `$routeIndex`** — the resolved layout→page chain and this scope's position in it (used by `slot()`).

---

## Components

A component is a `.scala` file resolved by kebab name (`MyTag` → `my-tag.scala`), auto-resolved at compile time (no import). Each component gets its own isolated scope, seeded with its props then its `init`.

```scala
// caller
UserCard(user = u, editable = true):
  p("extra child content")      // → captured as $content

// user-card.scala
div(cls = "card"):
  h2(user.name)
  if editable.toBool then button("Edit")
  slot()                         // renders the caller's children ($content)
```

- **Props** are named args at the call site, merged into the component's scope (untyped — a missing prop reads as `undefined`).
- **Content projection** — the `:` block's children are captured as `$content`; the component renders them with `slot()`. Children evaluate in the **caller's** scope.
- A name with no matching `.scala` file is **not** an error — it becomes a literal element (custom-element passthrough).

---

## Layouts

`layout.scala` in the current or parent directory is auto-applied. `slot()` renders the next page host in the resolved chain.

```scala
// layout.scala
html:
  body:
    nav:
      for t <- $titles do
        if t.href.nonEmpty then a(href = t.href)(t.label) else span(t.label)
    slot()
```

- `layout("my-layout")` — a leading directive call — overrides the auto-applied layout; `layout(None)` disables layout for this page.
- Layout `init` runs once per layout scope (reused layouts don't rerun).

---

## Forms

```scala
form(action = "/api/user/1", rest = "/api/user/1", href = "/user/1"):
  label(`for` = "name")("Name")
  input(id = "name", name = "name")
  button(`type` = "submit")("Save")
```

- `action` (required), `rest` (optional initial fetch), `href` (post-submit redirect).
- Initial `rest` response and submit `action` response both update `$rest`.
- Forms reject SSE: if `rest` returns `text/event-stream`, `$rest.status = 415` with an error.

> Keyword attribute names (`for`, `type`) are backticked: `` `for` = "name" ``, `` `type` = "submit" `` (see § Attributes).

---

## Page REST Source

A host invocation — a component or a form — takes a **`rest` attribute** (a named arg) holding a URL. On creation the host fetches it into its own scope, populating its `$rest`. If the response is `text/event-stream`, the connection upgrades to SSE streaming. `rest` is a reserved attribute (not a prop) and is the primary data-loading path.

```scala
// caller: UserCard fetches its own data
UserCard(rest = "/api/user/1000")

// user-card.scala — $rest is this host's fetch result
div:
  p($rest.data.name)
```

- The host's `$rest` holds `{ status, data, loading, headers, error }`; a plain-object response is shallow-merged into the host's scope (so fields like `user.name` read directly).
- SSE: per-event JSON merged into scope; reconnect backoff (3s→30s cap); 4xx (non-429) stops; 401 → `$user.logout()`.
- Scope-tied: navigation / element replacement cancels the reader.
- Forms reject SSE (`$rest.status = 415`) — see § Forms.

---

## Titles

```scala
title(s"User ${$page.args.head}", href = s"/user/${$page.args.head}")
```

- Text/expression label + optional `href`; last-rendered-wins per scope.
- `title(...)` is a runtime-recognized tag call — it emits no DOM and sets this scope's title.
- `$titles`: reactive child→root chain. `document.titleFn` folds it into `document.title`.

---

## Internationalization (i18n)

- **`$T`** — translation proxy, tracks `$user.lang`. Look up by dot (`$T.Hello`), backtick (`` $T.`Hello {name}` `` for keys with spaces/braces), or call (`$T("Hello {name}")`).
- Per-template `i18n"""…YAML…"""` interpolator — parsed (YAML) into this scope's translation map.
- Global `<root>/i18n.yaml`.
- Resolution: **source-major** — for each source in the chain (component → page → layout → global), try tiers exact → base → default; advance to the next source only on a total miss. The key string itself is the terminal fallback. (So an inner source's default-language entry wins over an outer source's exact-language entry — "per-template wins".)
- **`$user.lang_default`** — three-level fallback that drives the "default" step: hardcoded `en` → `<root>/i18n.yaml` override (`lang_default: zh_CN`) → REST-set at runtime.

---

## URL Handling / Routing

For a request path, the resolver probes candidates **in order** and stops at the first existing file: **exact** → **directory-index (`show.scala`)** → **right-peel** (shorten the path one segment at a time, each peeled tail becoming `$page.args`) → **`/404.scala`** (all segments as args). The candidate count is path-length-dependent.

Worked example — `/system/user/1/edit`:

| # | Candidate file | `$page.args` |
|---|----------------|--------------|
| 1 | `/system/user/1/edit.scala` | `[]` |
| 2 | `/system/user/1/edit/show.scala` | `[]` |
| 3 | `/system/user/1.scala` | `["edit"]` |
| 4 | `/system/user.scala` | `["1", "edit"]` |
| 5 | `/system.scala` | `["user", "1", "edit"]` |
| 6 | `/404.scala` | `["system", "user", "1", "edit"]` |

Same-origin `<a>` clicks use SPA navigation unless: no/empty `href`, hash-only, `target="_blank"`, modifier-key click, cross-origin, or earlier handler prevented default. Server returns `/index.html` for 404 (SPA routing).

---

## Security

- **Output escaping** — string children HTML-escaped; `raw(html)` for unescaped (trusted only).
- **URL navigation** — `navigateTo()` / `<a>` handling block `javascript:`, `vbscript:`, `data:` schemes (raise, no navigation); `http:`, `https:`, `mailto:`, `tel:` unaffected.
- **URL attributes** — `href`/`src`/`action`/etc.: script-bearing schemes are blocked at bind — `javascript:`/`vbscript:` everywhere, and `data:` in script-bearing contexts (`href`, `iframe`/`object`/`embed` `src`). Legitimate `data:` images/fonts and standard schemes (`http`/`https`/`mailto`/`tel`) are unaffected. All other values are applied verbatim — sanitize untrusted input for any remaining attribute-value concerns before binding.

---

## File Resolution

- Page source files are `.scala`. Routing and layout resolve by path.
- Custom tags: PascalCase call `MyTag` → `my-tag.scala` (current dir, then `/components/`).
- Kebab is the on-disk convention; PascalCase is the call-site convention.

---

## Toolchain

`scalapage` runs with **zero prerequisites** — an installed JVM is reused if present, and only if none is found does the first run download one (plus the compiler and linker) and cache them for later offline use. See § CLI for commands.

- **Dev** — `scalapage dev` serves pages with live reload.
- **Production build** — `scalapage dist` emits an optimized JS bundle.
- **Error fidelity** — compiler errors and stack traces point at your original `.scala` file and line, never at generated code.
- **Hot reload** — v1 reloads the full page on change (component-level HMR is not yet supported).
- **SSR** — not yet supported.

---

## CLI

`scalapage` is the single entry point. It runs with **zero prerequisites** — an installed JVM is reused if present (`JAVA_HOME`, then `java` on your `PATH`); only if none is found does the first run download one (plus the compiler and linker) and cache them. Subsequent runs are offline-capable.

```sh
scalapage <command> [flags]
```

Flags accept `--flag=value` or `--flag value`. Unknown flags error out with a non-zero exit.

### `init` — scaffold a project

```sh
scalapage init [dir]
```

Creates a starter project — a page, a layout, and a test file — in `dir` (default: the current directory). Refuses to overwrite a non-empty target.

### `dev` — development server

```sh
scalapage dev [--root=.] [--port=8000] [--api=URL] [--static=DIR]
```

Serves pages with **live reload** (v1 reloads the full page on change; component-level HMR is deferred). `--api` proxies API requests to a backend so a local page can talk to a remote/dev API.

### `dist` — production build

```sh
scalapage dist [--root=.] [--out=DIR]
```

Compiles and emits an **optimized JavaScript bundle** to `--out` (default: `./dist`) for deployment.

### `test` — declarative browser tests

```sh
scalapage test [--root=.] [--api=URL] [--static=DIR] [test_files...]
```

Runs `*.test.yaml` (see § Testing) in a headless browser. With no `test_files`, runs every `*.test.yaml` under `--root`. Exits `0` on pass, non-zero on failure — suitable for CI.

### Flags

| Flag | Applies to | Default | Meaning |
|------|-----------|---------|---------|
| `--root` | all | `.` | project root |
| `--port` | `dev` | `8000` | dev-server port |
| `--api` | `dev`, `test` | — | backend URL to proxy API requests to |
| `--static` | `dev`, `test` | — | extra static-assets directory |
| `--out` | `dist` | `./dist` | build output directory |

### Exit codes

| Code | Meaning |
|------|---------|
| `0` | success (`test`: all selected tests passed) |
| `1` | failure — compile/link, assertion, or write error |
| `2` | argument/flag error |
| `3` | toolchain/JVM bootstrap failure |

> `init` scaffolds a project — a starter page, layout, and a test file. The four commands cover the full dev / build / test / scaffold lifecycle with no extra tooling.

---

## Testing

Declarative browser tests in `*.test.yaml`, run via `scalapage test` (exits 0 on pass, 1 on failure). The DSL drives a headless browser and is language-agnostic — independent of Scala.js.

```yaml
login:
  login successfully:
    - goto: /login
      fill:
        "input[name=password]": demo
      click: "button[type=submit]"
      has: .logout
```

- **Structure** — a key whose value is a list is a test case; a key whose value is a map is a group. Nested group names flatten into the test name. Action groups run in list order; an omitted `goto` continues from the current page.
- **Action keys** — `goto`, `fill`, `select`, `click`, `url`, `has`, `no`, `wait`, `status`, `js`, `timeout` (default 5000ms).
- **Selector targets** (for `has`/`no`/`wait`) — string (CSS selector), object (selector + required text, multi-key in YAML order), or list (each item in order).

> The YAML DSL is language-agnostic; `scalapage test` runs it in a headless browser.
