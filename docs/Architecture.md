# ScalaPage Architecture

> **Status: DRAFT.** Compile pipeline (**hybrid**: source-to-source preprocessor for entry synthesis + `template` inline-macro via `scala.quoted` for post-typer rewrites; tags/children/scope resolve at runtime via `scala.Dynamic`), scope (`js.Dynamic`), reactivity (re-execute), and toolchain (scala-cli launcher — JVM auto-fetched if none detected — + Scala.js + snabbdom) are described. Each subsystem's decision is recorded inline; the Decisions index lists every resolved choice.

This document is the source of truth for runtime and compiler design. Spec-prose: function-first, nested bullets show the call graph, branching is explicit.

**Build pipeline**

ScalaPage compiles a body-only `.scala` template via a **hybrid**: a **source-to-source preprocessor** (toolchain-owned) performs **entry synthesis** — verbatim brace-wrapping the body inside a `template { … }` call on a synthesized `Page` subclass — and a **`template` inline macro** (`scala.quoted`) performs the post-typer rewrites. Everything else (tags, children, attributes, scope, reactivity) is **runtime**, resolved through `scala.Dynamic`. There is **no compiler plugin**.

> **Decision.** A pure parser-level compiler plugin is **not achievable on stable Scala 3.x**: `ResearchPlugin` is nightly-only, and `StandardPlugin` phases run on *typed* trees, post-parsing. A body-only template whose top level is bare tag expressions is not parseable Scala, so no plugin phase can synthesize the wrapper. Two consequences. (1) **Entry synthesis is textual** — a preprocessor verbatim-wraps the body; no re-indentation, so columns are unchanged and the line offset is a *constant* +1 (trivially mapped, cannot drift). (2) **The semantic rewrites are a post-typer `scala.quoted` macro, not a compiler plugin.** The body is injected as the argument to `template { … }`; it typechecks inside `Page`'s Dynamic context (so bare `div` resolves), and the macro lowers it (statement-lowering + safe-access) on the *typed* tree, preserving native `Position`s — diagnostics point at the user's real file/line with **zero offset remapping**. This trades the plugin's dotc-internal-API churn and full-version cross-publishing for the stable `scala.quoted` API (LTS-stable, no per-version publishing). **Open risk:** whether every rewrite the earlier design assumed pre-typer (notably statement-lowering of `tag:` shapes) survives the move to post-typer — that is the de-risking spike. **Fallback** if the macro proves infeasible: the simplest possible user-visible header. The earlier "plugin-primary" vs "preprocessor-fallback" verdict (from prior design research) is now superseded for the rewrite phases by the macro.

`compileProject(root: Path): Bundle` — discovers and compiles **all** pages, components, layouts, and i18n into one bundle:
- `preprocess(source)` (**toolchain, preprocessor**) → (a) **rewrite** every bare tag call to `this.<tag>` (line-preserving; `$`-prefixed framework globals left verbatim; Scala keywords like `if`/`for`/`val` excluded; lambda params added to `bound`), and (b) brace-wrap the rewritten body inside a `template { … }` call on a synthesized module (`Page` for pages, `Component` for components, `LayoutHost` for layouts). The base class is a parameter so the same preprocessor serves all three.
- **page discovery**: walk `root/**/*.scala` (excluding `layout.scala`, `components/`, `layouts/`, work dirs). Route = relative path without extension; `page.scala` → `/`. Each page → `object Page_<sanitized> extends Page`.
- **component discovery**: `root/components/*.scala` (kebab-name → PascalCase object extends `Component`).
- **layout discovery**: `root/layout.scala` (default) + `root/layouts/*.scala` (named, extends `LayoutHost`).
- **i18n.yaml**: if `root/i18n.yaml` exists, parse (SnakeYAML Engine on the JVM) → generate `I18nGlobal.init()` with `T.load` calls per language.
- **generated registry**: `Pages` (route table: `js.Dictionary[Page]`), `Layouts` (active default + named `js.Dictionary[LayoutHost]`), `ClientMain` (routing-aware entry).
- `parse + typecheck` → Scala 3 typed AST. `Page extends scala.Dynamic`; bare tag calls were rewritten to `this.<tag>`, so Dynamic intercepts — `applyDynamic` (positional children), `applyDynamicNamed` (named attributes), `selectDynamic` (bare leaves). `$`-prefixed identifiers resolve as framework globals (`$T`, `$page`).
- `template` macro expansion (**`scala.quoted`, post-typer**) → (see line 16 above for full detail).
- `scalajsCompile(ast)` → JS module; `link` → single browser bundle referencing snabbdom as a global.
  - `runtime` = ScalaPage's own Scala.js runtime (Dynamic hooks, `currentScope` accumulator, scheduler, router, `$rest` via `fetch`) + **snabbdom** (JS VDOM, via Scala.js interop)
- emit page bundle to dev server / dist

**Tag resolution (runtime, on `Page` / `Dynamic`)**

`Page extends scala.Dynamic`; the hooks `applyDynamic` (positional children), `applyDynamicNamed` (named attributes), `selectDynamic` (bare leaves) **construct and return** `Node.Tag` values. They do **not** append to any scope — the `template` macro (post-typer) is what emits the `currentScope.append(...)` side effects (see §Build pipeline). Tag names are kebab-cased at runtime (`MyTag` → `my-tag`); `cls` is aliased to `class`. Guard attributes `$role`/`$lang` are stripped before the tag is emitted (the tag is skipped entirely if the guard fails).

`Page extends scala.Dynamic`. Each hook constructs an `Node.Tag` and appends it to the current scope accumulator:

`applyDynamic(name)(args)` / `applyDynamicNamed(name)(kv)`
- `kebab(name)` → tagname (`"MyTag"` → `"my-tag"`, `"div"` → `"div"`)
- `resolveTag(tagname)`:
  - if `findComponent(tagname)` (component registry) → `renderComponent(tagname, args)`
  - else → `Node.Tag(tagname, attrsFrom(args))` — known HTML element, or a custom/unknown literal element
- append to `currentScope` (side effect); return the tag

`selectDynamic(name)`: bare leaf → `applyDynamic(name)()`

`attrsFrom(args)`: **named args** → attributes (`cls` aliased to `class`); a `:` block → children (see § Children).

Any name resolves (3rd-party custom elements and future HTML names pass through verbatim). Tag construction outside a render context (e.g. a stray unresolved call inside an event handler) is guarded: it throws at runtime ("tag constructed outside render") rather than silently emitting a node — so handler typos surface as runtime errors (like JavaScript). There is **no compile-time name checking** (by design — templates and scope are dynamic, like JS).

**Children & siblings (runtime accumulator)**

Source syntax: a `:` child-block is delivered by **Scala 3 fewer-braces** (`tag:` ≡ `tag.apply(block)`).

A tag's hook pushes a fresh child `Scope` onto a mutable `currentScope` stack, runs the block, and pops it:
- each nested tag call appends to `currentScope` in source order (side effect)
- the block's return value is ignored; the accumulated children become the tag's children

`Node.Tag` carries `name: String`, `attrs: Map[String, Any]`, `children: List[Node]`.

> **Impure by design.** Child calls look like pure expressions but the **`template` macro** (post-typer) lowers each into a `currentScope.top.append(expr)` side effect — the cost of indentation-based siblings over a runtime `Dynamic` core. Children are not first-class reusable values.

**Reactivity — re-execute**

`render(): VNode`
- a scope write (`updateDynamic`) → `scheduleRerender()` (microtask-batched)
- the queued task re-invokes the scope's `render`, producing a fresh `VNode` tree; clean/disposed scopes are skipped
- DOM patched from the new tree (full re-render of the scope)
- `init` runs once per scope lifetime; not re-run on re-render
- event handlers are Scala lambdas (`onclick = (e => …)`); writes inside them (`count = x`) resolve at runtime via `updateDynamic` → re-render. No plugin rewrite involved
- **Forced refresh**: `refreshPage()` re-renders after direct mutation of shared globals (e.g. `$user.lang`) that bypass `updateDynamic`

**Scope & state — `js.Dynamic`**

`Scope` is a `js.Dynamic` JS object (Scala.js). One uniform model for init state and REST data — both are JS values.

- read: `count` → resolves at runtime to `scope.count` (the scope is `js.Dynamic`, so bare reads are `selectDynamic`); nested `user.name` → `scope.user.name` (native Dynamic)
- write: `count = x` → `scope.count = x` (`updateDynamic`) → `scheduleRerender()` (microtask-batched).
- REST merge: `fetch(url).json()` yields a native JS object; its fields are copied into the scope (shallow, skipping `$*`); `$rest.data` holds the last payload.
- arithmetic: the framework ships default-imported extension methods on `js.Any` for `+ - * /` (and comparisons) so `count + 1` typechecks; string/array operations use native JS accessors.
- typing: dynamic — field typos resolve to `undefined` at runtime (no compile-time field checking). `$*` names are reserved for framework globals.

> **Decision.** Rejected: inferred-typed scope (infeasible — REST data has no compile-time type); typed reactive cells / record-copy (diverge from the assignment UX); uJson `Map[String, JsonValue]` (needs a JSON lib + a plugin field-access rewrite, whereas `js.Dynamic` gives bare nested field access natively).

**Lifecycle (`init`) — runtime self-guard**
- `init { … }` is a normal call (not plugin-hoisted). The scope carries a transient `$init` flag, set on scope creation.
- `init` runs its closure only while `$init` is set, then clears the flag → the body executes once per scope lifetime.
- Writes during the `init` closure skip `scheduleRerender` (the first render is already underway).
- **Scope recreation (007 US3)**: `ClientMain.goto` calls `resetForRender()` on each navigation → `scope.reset()` re-sets `$init` → `init` re-runs for the new page lifetime. Per-render directives (`pageTitle`, `cssScopeVal`, `layoutDisabled`, `layoutName`) are also reset.
- Components override `init` to check `instScope.inInit` (per-instance, not the singleton Page scope).
- New scope (route/layout/component/form creation) → `$init` set again → `init` re-runs. Reused scopes keep the cleared flag.
- `init` is for local defaults; asynchronous data (`$rest`) is read directly in the render tree, not copied in `init`.
- **Scope-level primitive (milestone sequencing)** — the `$init` flag + self-guarding `init` closure is a shared *scope-level* mechanism. It is consumed in milestone (5) (layouts, in a layout-scope form) and generalized in milestone (6) (components + `$key` + lifecycle). It is not solely a milestone-(6) concern; layouts depend on the primitive, milestone (6) generalizes it.

**File resolution (runtime, in-browser)**

The route table (`Pages.routes: js.Dictionary[Page]`) is a **build artifact** compiled into the bundle. At runtime:
- `Router.resolveRoute(pathname, exists)` walks: exact `/s1/…/sN.scala` → `show.scala` → right-peel → `/404.scala`. The `exists` predicate checks the route table (try/catch on `js.Dictionary` — `apply` throws `NoSuchElementException` for missing keys).
- `$page.args` = unmatched segments (a typed `js.Array[String]`, indexable: `$page.args(0)`). Set by `ClientMain` per navigation.
- `ClientMain.goto(pathname)` resolves the route, sets args, calls `resetForRender()` (scope recreation — `init` re-runs), renders the page (+ optional layout).
- SPA navigation: `SpaNav.maybeIntercept` checks the exclusion matrix on `<a>` clicks; `navigateTo(path)` does `history.pushState` + `goto`. Scheme-blocked.

**Component rendering**

`Component extends Page` (singleton object per file). Each call:
- `MyTag(name = x)` → `applyDynamicNamed("apply")` → returns a deferred **`ComponentInstance`** (extends `Node`).
- `Scope.buildParent` detects `ComponentInstance` → calls `comp.renderWithSlot(props, kids)` (slot projection).
- `VNode.from` detects `ComponentInstance` (no `:`-block) → calls `renderWithSlot(props, Nil)`.
- `renderWithSlot`: creates an **isolated scope** (seeded with props), saves/restores `instScope` + `instSlot`, calls `render`.
- **`$key`**: if present in props, the scope is **persisted** in a `keyScopes` map (keyed by the `$key` value). Re-renders reuse the same scope → state survives reorders.
- **Handler-driven state**: event-handler lambdas (`Function0`/`Function1`) are **wrapped** in `applyDynamicNamed` to capture+restore `instScope` before calling — so `onclick` writes land in the correct keyed scope. Scope writes trigger `Component.rerenderFn` (deferred via `setTimeout(0)` to avoid reentrant snabbdom patching) → full page re-render.
- `slot()` inside the component pushes `instSlot` (the caller's children, already lowered into `List[Node]`) into `currentScope`.
- `init` is overridden to check `instScope.inInit` (per-instance, not the singleton Page scope).

**Layouts & slot**

`LayoutHost extends Page` — a body-only `layout.scala` auto-applied around every page.
- `ClientMain` wraps the page's render: `layout.bindSlot(pageContent); layout.render`. The layout body calls `slot()` to render the page at the chosen position.
- **`layout("name")`** directive → `ClientMain` selects from `Layouts.named` (a `js.Dictionary[LayoutHost]` built from `layouts/*.scala`).
- **`layout(None)`** directive → page renders bare (no layout).
- `Layouts.active` = the default root `layout.scala` (if present).
- If no `layout.scala` exists and no `layout("name")` is given, the page renders bare.

**`$rest` / SSE — Scala.js-native**

`Rest.loadInto(scope, url)` — fetches `url` via the browser `fetch` API:
- **JSON mode** (default): GET, parse body as JSON, write `{status, data, error}` into `scope.rest`, re-render.
- **SSE mode** (`Content-Type: text/event-stream`): upgrade to streaming — `ReadableStream` reader, parse SSE frames (`data:` lines), JSON-parse each event, shallow-merge into scope (skipping `$*` keys), re-render per event. Reconnect: exponential backoff (3s→30s cap) on network error / stream end.
- `Rest.submit(action, formData, href, scope)` — POST form data; on 2xx, `navigateTo(href)`; always write `scope.rest`.
- The `form(action=…, rest=…, href=…)` host (`Page.applyDynamicNamed("form")`) wires initial-fetch + submit handler (FormData + preventDefault).
- (Spec form: `$rest`; current impl uses scope-resident `rest`. Full per-host `$rest` isolation + `AbortController` cleanup are future refinements.)

**i18n — translation proxy + layered source chain**

`T` (default-package `object`, alias `$T`) — a `scala.Dynamic` translation proxy.
- `T.Hello` / `T("Hello")` → `selectDynamic`/`applyDynamic` → lookup in layered dicts.
- `T.load(lang, entries)` pushes a **layer** (innermost source wins): component → page → layout → global. Lookups walk layers top-down; key string is the terminal fallback.
- `T.setLang(lang)` switches language + triggers re-render (via `T.onChange`, registered by `ClientMain`).
- **`i18n.yaml` auto-load**: the build pipeline parses `root/i18n.yaml` (SnakeYAML Engine on JVM) → generates `I18nGlobal.init()` with `T.load` calls. Called by `ClientMain` before first render.
- Per-template `i18n"""…"""` interpolator: the preprocessor parses the YAML inline and emits `T.load(...)` calls (build-time, no YAML in the browser bundle). Also: `i18n("key", "lang:value, …")` call form.
- Base/default three-level fallback (exact → base → `lang_default` → key) implemented via `T.defaultLang`. `lang_default` parsed from `i18n.yaml` at build time. `{name}` named placeholder interpolation via `applyDynamicNamed`. `$user.lang` synced via `T.setLang`.

**Scoped CSS**

`css("…")` on `Page` — declares styles scoped to this template.
- Generates a unique `data-sp` scope id, rewrites each CSS selector to `[data-sp="<id>"] <selector>`, injects a `<style>` (once).
- `ClientMain` attributes the page's root element with `data-sp="<id>"` so the scoped selectors match only this template's elements.

**Framework globals (implemented)**
- `$T` — translation proxy (alias for `T`). `$T.Hello` → translation lookup.
- `$page` — page-scoped data. `$page.args` = the route's unmatched segments as a typed `js.Array[String]` (indexable). Set by `ClientMain` per navigation.
- `$*` preprocessor support: `$`-prefixed identifiers are left verbatim by the preprocessor (not rewritten to `this.`).
- `$user` (lang, lang_default, name, roles, loginUrl, setAuthHeader, authHeader, logout) — Scala object in default package; `$user.authHeader` wired into `Rest` fetches via callback. `$scope.data` exposes the current scope's raw data. `$parentScope` available inside components (reads the page scope). `$routeChain`/`$routeIndex` declared (paths/index).

**Security**

`text(s: String): VNode`
- HTML-escape → text node

`raw(html: String): VNode`
- unescaped (trusted only)

`navigateTo(url: String): Unit`
- if scheme ∈ {`javascript:`, `vbscript:`, `data:`} → `throw BlockedScheme`
- else → SPA navigate
- `<a>` click handler uses the same rule

`bindUrlAttr(attr, value)`:
- script-bearing schemes blocked at bind: `javascript:`/`vbscript:` rewritten to `about:invalid` (or blocked) on **all** URL-attribute bindings; `data:` blocked only in script-bearing contexts (`href`, `iframe`/`object`/`embed` `src`), permitted elsewhere (e.g. `data:` images, fonts). Standard schemes (`http`/`https`/`mailto`/`tel`) and all other values applied verbatim via `setAttribute`; remaining attribute-value sanitization is the author's responsibility.

**Decisions**

- Entry synthesis & rewrites (build pipeline) — **decided**: a **source-to-source preprocessor** verbatim-wraps the body inside a `template { … }` call on a synthesized `Page` subclass (constant +1 line offset, no re-indentation → not fragile, no header in user code). A **`scala.quoted` macro** (`inline def template`) performs the statement-lowering and safe-access rewrites **post-typer**, replacing the earlier compiler-plugin rewrite phases. Rationale: a pure parser-level plugin is infeasible on stable Scala 3.x (`ResearchPlugin` nightly-only); the macro runs on the stable `scala.quoted` API (no full-version cross-publishing) and preserves native `Position`s (no offset remapping). **Open risk** — whether all rewrites assumed pre-typer survive post-typer — is the de-risking spike. **Fallback**: the simplest possible user-visible header. Supersedes the earlier "plugin handles rewrites" framing from prior design research.
- Tag dispatch & children — **decided**: `Page extends scala.Dynamic`; the hooks `applyDynamic` (positional children) / `applyDynamicNamed` (named attributes) / `selectDynamic` (bare leaves) build an `Node.Tag` and append to a mutable `currentScope` accumulator at runtime. The preprocessor rewrites bare tag calls to `this.<tag>` — the spike proved implicit-`this` Dynamic interception does NOT work in Scala 3 but explicit-`this.` does, so the rewrite is the validated bridge (line-preserving; constant +1 line offset retained; `-language:dynamics` is a project flag). Children are collected by the statement-lowering the `template` macro performs (post-typer, unwrapping `Inlined`/`Typed`/`Repeated` (varargs) frames to reach the real `Block`; child-blocks are matched in the two Dynamic-coalesced shapes — `X.apply(block)` for `name(args):` and `applyDynamic("name")(block)` for the leaf `name:` — and recursively lowered with a child-scope push/pop), not by tag dispatch. Trade-offs accepted: children are impure (mutate `currentScope`); name resolution is fully dynamic (no compile-time checking — handler typos surface at runtime via a render-context guard). Rejected: implicit-`this` Dynamic interception (infeasible — validated by the milestone-1 spike).
- Attributes — **decided**: named args (`key = value`) captured at runtime via `applyDynamicNamed`; `cls`→`class` alias; keyword names backticked. Attrs and children are positionally distinct (no mixing ambiguity).
- CSS — **decided**: template-level `css"…"` / `scss"…"` / `sass"…"` string interpolators, scoped to the template (per-template `data-scope`); `scss`/`sass` preprocessed; scoped by default, `scoped = false` opt-out.
- Guard attributes — **decided**: `$role`/`$lang` are `$`-prefixed (no collision with ARIA `role`); a tag renders only for matching `$user.roles` (OR) / `$user.lang`.
- Scope & State — **decided**: `js.Dynamic` scope, assignment reads/writes, dynamic typing.
- Reactivity — **decided**: re-execute (scope write → microtask re-render); handlers are Scala lambdas.
- Lifecycle (`init`) — **decided**: `init { … }` closure, self-guards via a scope `$init` flag (no plugin hoisting), runs once per scope lifetime.
- Components — **decided**: compile-time registry; props (named args) merged into an isolated `js.Dynamic` scope; `$content`/`slot()` projection (children evaluate in caller's scope).
- Layouts — **decided**: `layout("name")` leading directive call (override) / `layout(None)` (disable); else nearest `layout.scala`; `slot()` renders the chain.
- `$rest`/SSE — **decided**: `rest` attribute on host invocations; Scala.js-native fetch/`ReadableStream`/`AbortController`. Framework globals are `js.Dynamic`.
- Toolchain — **decided**: `scalapage` is a **shell-script launcher** that downloads scala-cli's **native launcher** for the detected OS/arch via `curl`/`wget` — reusing scala-cli's own bootstrap-launcher mechanism, including the **`-static` Alpine/musl** build and a Windows `.bat`/PowerShell twin (no JVM, no `cs`/coursier command required to start — the end user needs nothing pre-installed, not even scala-cli; works on Linux glibc, Alpine/musl, macOS, and Windows). The scala-cli native binary then fetches/caches a JVM **only if none is detected** (lookup order: `JAVA_HOME` → `java` on `PATH` → fetch via scala-cli's **bundled** coursier), scalac, and the Scala.js linker (zero prerequisites; an installed JVM is always reused, never re-downloaded; JVM-only, no sbt — scala-cli uses coursier *internally*; the user never needs a standalone `cs`); runtime = Scala.js self + snabbdom VDOM; full-page reload for HMR (component HMR deferred); SSR deferred; testing via **Playwright for Java** (JVM-native binding — bundles its own driver, so **no user-installed Node.js** is required, and downloads/caches its own headless chromium on first use, so **no user-installed chromium** is required) — the `test` path is JVM-only, **not an exception** to it; a `SCALAPAGE_BROWSER_PATH` override points at a system chromium when one is present.
- Entry-synthesis wrapper naming — **decided**: the synthesized per-file page module object is named `Page$` (internal; representative name), **not** `$T`. The earlier `object $T extends Page` collided with the `$T` translation proxy; the wrapper is renamed (the proxy keeps the author-facing `$T` name). Rationale: the wrapper is internal/synthesized, the proxy is the documented author surface (ReferenceGuide §i18n); renaming the internal is lower-impact.
- Framework globals (`$T`) — **decided**: `$T` is a `scala.Dynamic` dispatcher (select/apply hooks, peer to `Page`), **not** a plain `js.Dynamic`. A plain `js.Dynamic` literal cannot intercept arbitrary property names or the call syntax; `scala.Dynamic` is the sanctioned mechanism (the same pattern `Page` uses for tags), and a JS-`Proxy`-backed `$T` is rejected (Principle II). `$T` participates in the `js.Dynamic` scope world (reads `$user.lang`, walks `js.Dynamic` maps) but is itself a `scala.Dynamic` proxy.
- Titles — **decided**: `title(label, href?)` is a reserved-name **no-DOM directive** (peer to `layout(...)`), recognized in the runtime Dynamic tag-dispatch hook; it returns a no-DOM sentinel the accumulator skips and writes `scope.$title` as a render-time side effect (last-rendered-wins per scope; does **not** enqueue a re-render). `$titles` is composed **child→root** by walking the scope-parentage link (`$parentScope`) — pulled during render, no signals. A **post-render scheduler step** folds `$titles` into `document.title` (default separator chosen at implementation time; a pluggable fold hook is out of scope for v1). None of this invents a new reactivity primitive; it stays within `js.Dynamic` + the re-execute scheduler.
- Internationalization (i18n) — **decided**: `$T` is a `scala.Dynamic` proxy (see Framework globals). Resolution is **source-major**: for each source in the chain (component → page → layout → global) try tiers exact → base(lang) → default(`$user.lang_default`); advance to the next source only on a total miss; the key string is the terminal fallback. Per-template `i18n"""…"""` and the global `<root>/i18n.yaml` are parsed **build-time on the JVM** (SnakeYAML Engine) and lowered to `js.Dynamic` maps — no YAML library in the browser bundle. A language switch mutates `$user.lang` + `refreshPage()` → shared scheduler → full re-render (no signals).
- Multi-page compile — **decided (impl)**: all page/component/layout files compile into **one bundle** with a route table (`Pages.routes`), not per-page bundles. The route table is a build artifact; `Router.resolveRoute` runs in-browser. `$page.args` is a typed `js.Array[String]` (not `js.Dynamic`) so `$page.args(0)` indexing works.
- Component `ComponentInstance` — **decided (impl)**: `MyTag(props)` returns a deferred `ComponentInstance extends Node`; `Scope.buildParent` + `VNode.from` detect it and call `renderWithSlot` — this enables `slot()` projection (children captured before render). `$key` → persistent scope in a `keyScopes` map (state survives reorders). Event handlers are **wrapped** in `applyDynamicNamed` to capture+restore `instScope` so handler writes land in the correct keyed scope. Component-scope writes trigger re-render via `setTimeout(0)` (deferred — avoids reentrant snabbdom patching during event dispatch).
- `$*` preprocessor — **decided (impl)**: `$`-prefixed identifiers are left **verbatim** (not rewritten to `this.`) — the preprocessor detects `$` + identifier and outputs the whole token as-is. This enables the documented `$T.Hello`, `$page.args` author surface without macro intervention.
- i18n layered dicts — **decided (impl)**: `T.load` **pushes** a dict layer (innermost source wins); lookups walk layers top-down. This gives the source chain (component → page → layout → global) without per-template scope tracking. `i18n.yaml` auto-load generates `T.load` calls at build time.
