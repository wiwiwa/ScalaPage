# ScalaPage Architecture

> **Status: DRAFT.** Compile pipeline (**hybrid**: source-to-source preprocessor for entry synthesis + `template` inline-macro via `scala.quoted` for post-typer rewrites; tags/children/scope resolve at runtime via `scala.Dynamic`), scope (`js.Dynamic`), reactivity (re-execute), and toolchain (scala-cli launcher — JVM auto-fetched if none detected — + Scala.js + snabbdom) are described. Each subsystem's decision is recorded inline; the Decisions index lists every resolved choice.

This document is the source of truth for runtime and compiler design. Spec-prose: function-first, nested bullets show the call graph, branching is explicit.

**Build pipeline**

ScalaPage compiles a body-only `.scala` template via a **hybrid**: a **source-to-source preprocessor** (toolchain-owned) performs **entry synthesis** — verbatim brace-wrapping the body inside a `template { … }` call on a synthesized `Page` subclass — and a **`template` inline macro** (`scala.quoted`) performs the post-typer rewrites. Everything else (tags, children, attributes, scope, reactivity) is **runtime**, resolved through `scala.Dynamic`. There is **no compiler plugin**.

> **Decision.** A pure parser-level compiler plugin is **not achievable on stable Scala 3.x**: `ResearchPlugin` is nightly-only, and `StandardPlugin` phases run on *typed* trees, post-parsing. A body-only template whose top level is bare tag expressions is not parseable Scala, so no plugin phase can synthesize the wrapper. Two consequences. (1) **Entry synthesis is textual** — a preprocessor verbatim-wraps the body; no re-indentation, so columns are unchanged and the line offset is a *constant* +1 (trivially mapped, cannot drift). (2) **The semantic rewrites are a post-typer `scala.quoted` macro, not a compiler plugin.** The body is injected as the argument to `template { … }`; it typechecks inside `Page`'s Dynamic context (so bare `div` resolves), and the macro lowers it (statement-lowering + safe-access) on the *typed* tree, preserving native `Position`s — diagnostics point at the user's real file/line with **zero offset remapping**. This trades the plugin's dotc-internal-API churn and full-version cross-publishing for the stable `scala.quoted` API (LTS-stable, no per-version publishing). **Open risk:** whether every rewrite the earlier design assumed pre-typer (notably statement-lowering of `tag:` shapes) survives the move to post-typer — that is the de-risking spike. **Fallback** if the macro proves infeasible: the simplest possible user-visible header. The earlier "plugin-primary" vs "preprocessor-fallback" verdict (from prior design research) is now superseded for the rewrite phases by the macro.

`compilePage(source: Path): PageModule`
- `preprocess(source)` (**toolchain, preprocessor**) → (a) **rewrite** every bare tag call to `this.<tag>` (line-preserving — same line; columns may shift within the line; Scala keywords like `if`/`for`/`val` excluded), and (b) brace-wrap the rewritten body as the argument to a `template { … }` call on a synthesized `Page` subclass: `object Page$ extends Page { def render(using LayoutChain): Node = template {` *<body, rewritten>* `} }`. **No re-indentation** — body lines keep their position; the line offset is a constant +1 (the single prologue line), mapped trivially. (The spike proved bare tags don't intercept `scala.Dynamic` on implicit `this`; the explicit-`this.` rewrite is the validated bridge to Dynamic for both positional children and named attributes.)
- `parse + typecheck` → Scala 3 typed AST on the synthesized wrapper. `Page extends scala.Dynamic`; bare tag calls were rewritten to `this.<tag>`, so Dynamic intercepts on the explicit `this.` receiver — `applyDynamic` (positional children), `applyDynamicNamed` (named attributes), `selectDynamic` (bare leaves) — at typer. (Implicit-`this` Dynamic interception does NOT work in Scala 3; `-language:dynamics` is a project compiler flag.)
- `template` macro expansion (**`scala.quoted`, post-typer**) → `inline def template(inline body: Node): Node = ${ Template.lower('body) }`. `Template.lower` walks the typed body tree and (a) lowers standalone child statements into `currentScope.top.append(…)` (descending into `if`/`for…do`/`while`/lambda bodies), and (b) rewrites nested `selectDynamic` chains on `js.Dynamic` receivers to short-circuit to `UndefinedDynamic` (safe-access). Trees carry their **native `Position`**, so user diagnostics point at the real `.scala` source with no offset remapping. See § Children & siblings and § Scope & state.
- `scalajsCompile(ast)` → JS module exporting the `Page` subclass; source maps point at the user's `.scala` (macro positions are native; the synthesis contributes only the constant +1 offset).
- `link(pageModule, runtime)` → page bundle
  - `runtime` = ScalaPage's own Scala.js runtime (Dynamic hooks, `currentScope` accumulator, scheduler, router, `$rest` via `fetch`) + **snabbdom** (JS VDOM, via Scala.js interop)
- emit page bundle to dev server / dist

**Tag resolution (runtime, on `Page` / `Dynamic`)**

`Page extends scala.Dynamic`. Each hook constructs an `HtmlTag` and appends it to the current scope accumulator:

`applyDynamic(name)(args)` / `applyDynamicNamed(name)(kv)`
- `kebab(name)` → tagname (`"MyTag"` → `"my-tag"`, `"div"` → `"div"`)
- `resolveTag(tagname)`:
  - if `findComponent(tagname)` (component registry) → `renderComponent(tagname, args)`
  - else → `HtmlTag(tagname, attrsFrom(args))` — known HTML element, or a custom/unknown literal element
- append to `currentScope` (side effect); return the tag

`selectDynamic(name)`: bare leaf → `applyDynamic(name)()`

`attrsFrom(args)`: **named args** → attributes (`cls` aliased to `class`); a `:` block → children (see § Children).

Any name resolves (3rd-party custom elements and future HTML names pass through verbatim). Tag construction outside a render context (e.g. a stray unresolved call inside an event handler) is guarded: it throws at runtime ("tag constructed outside render") rather than silently emitting a node — so handler typos surface as runtime errors (like JavaScript). There is **no compile-time name checking** (by design — templates and scope are dynamic, like JS).

**Children & siblings (runtime accumulator)**

Source syntax: a `:` child-block is delivered by **Scala 3 fewer-braces** (`tag:` ≡ `tag.apply(block)`).

A tag's hook pushes a fresh child `Scope` onto a mutable `currentScope` stack, runs the block, and pops it:
- each nested tag call appends to `currentScope` in source order (side effect)
- the block's return value is ignored; the accumulated children become the tag's children

`HtmlTag` carries `name: String`, `attrs: Map[String, Any]`, `children: List[Node]`.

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
- New scope (route/layout/component/form creation) → `$init` set again → `init` re-runs. Reused scopes keep the cleared flag.
- `init` is for local defaults; asynchronous data (`$rest`) is read directly in the render tree, not copied in `init`.
- **Scope-level primitive (milestone sequencing)** — the `$init` flag + self-guarding `init` closure is a shared *scope-level* mechanism. It is consumed in milestone (5) (layouts, in a layout-scope form) and generalized in milestone (6) (components + `$key` + lifecycle). It is not solely a milestone-(6) concern; layouts depend on the primitive, milestone (6) generalizes it.

**File resolution**

`findComponent(name: String): Option[Path]`
- search current dir, then `/components/`
- return first `name.scala`

`findPage(urlPath: String): PageModule`
- **resolveRoute** (route-resolution algorithm, `.scala` extension):
  - try `/a/b/c.scala`, then `/a/b/c/show.scala`, then peel one segment left, …, finally `/404.scala`
  - remaining unmatched segments → `$page.args`

**Component rendering**

`renderComponent(name: String, props: Map[String, Any], content: => Node): Node`
- `load(name)` → the compiled component module (from the compile-time registry)
- create an isolated `js.Dynamic` scope; merge `props` (named args from the call site) into it; store `content` (the caller's `:`-block children) as `$content`
- run the component's `init` (self-guarded), then its `render`
- `slot()` inside the component renders `$content`; `content` is evaluated in the **caller's** scope (closure captured by the caller)
- props are untyped (merged into a `js.Dynamic` scope); a missing prop reads as `undefined`

**Layouts & slot**

`slot()(using chain: LayoutChain): Node`
- render the next page host in the resolved layout chain

`resolveLayout(page: Page): Option[Layout]`
- a leading `layout("name")` call (recognized by the runtime Dynamic hook) overrides the default; `layout(None)` disables
- otherwise: nearest `layout.scala` in this dir or parents (file convention)
- layout `init` self-guards (runs once per layout-scope lifetime; reused layouts don't re-run)

**`$rest` / SSE — Scala.js-native**

`rest` is a reserved attribute on a host invocation (component/form). On host creation:
- `fetch(url)`; on `Content-Type: text/event-stream` → upgrade to streaming (fetch + `ReadableStream`, parse SSE frames)
- per event: JSON-parse → shallow-merge into the host's scope (skipping `$*`); store in `$rest.data`
- reconnect: 5xx/429/network → exp. backoff (3s→30s cap); other 4xx → stop; 401 → `$user.logout()`
- scope-tied: an `AbortController` cancels the reader on navigation / element replacement / scope disposal
- forms reject SSE (`$rest.status = 415`)

Interop is direct Scala.js JS-interop (`fetch`, `Response`, `ReadableStream`, `AbortController`) — no JSON lib, no facade hurdles. `$rest` is a `js.Dynamic` value.

**Framework globals**
- `$rest`, `$page`, `$user`, `$titles`, `$scope`, `$parentScope`, `$routeChain`/`$routeIndex` — `js.Dynamic` values (follows Scope & State). `$T` is a `scala.Dynamic` translation proxy (peer to `Page`), **not** a plain `js.Dynamic` — it intercepts arbitrary key lookups (dot / backtick / call) and walks `js.Dynamic` scope maps; see Decisions.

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
- Tag dispatch & children — **decided**: `Page extends scala.Dynamic`; the hooks `applyDynamic` (positional children) / `applyDynamicNamed` (named attributes) / `selectDynamic` (bare leaves) build an `HtmlTag` and append to a mutable `currentScope` accumulator at runtime. The preprocessor rewrites bare tag calls to `this.<tag>` — the spike proved implicit-`this` Dynamic interception does NOT work in Scala 3 but explicit-`this.` does, so the rewrite is the validated bridge (line-preserving; constant +1 line offset retained; `-language:dynamics` is a project flag). Children are collected by the statement-lowering the `template` macro performs (post-typer, unwrapping `Inlined`/`Typed`/`Repeated` (varargs) frames to reach the real `Block`; child-blocks are matched in the two Dynamic-coalesced shapes — `X.apply(block)` for `name(args):` and `applyDynamic("name")(block)` for the leaf `name:` — and recursively lowered with a child-scope push/pop), not by tag dispatch. Trade-offs accepted: children are impure (mutate `currentScope`); name resolution is fully dynamic (no compile-time checking — handler typos surface at runtime via a render-context guard). Rejected: implicit-`this` Dynamic interception (infeasible — validated by the milestone-1 spike).
- Attributes — **decided**: named args (`key = value`) captured at runtime via `applyDynamicNamed`; `cls`→`class` alias; keyword names backticked. Attrs and children are positionally distinct (no mixing ambiguity).
- CSS — **decided**: template-level `css"…"` / `scss"…"` / `sass"…"` string interpolators, scoped to the template (per-template `data-scope`); `scss`/`sass` preprocessed; scoped by default, `scoped = false` opt-out.
- Guard attributes — **decided**: `$role`/`$lang` are `$`-prefixed (no collision with ARIA `role`); a tag renders only for matching `$user.roles` (OR) / `$user.lang`.
- Scope & State — **decided**: `js.Dynamic` scope, assignment reads/writes, dynamic typing.
- Reactivity — **decided**: re-execute (scope write → microtask re-render); handlers are Scala lambdas.
- Lifecycle (`init`) — **decided**: `init { … }` closure, self-guards via a scope `$init` flag (no plugin hoisting), runs once per scope lifetime.
- Components — **decided**: compile-time registry; props (named args) merged into an isolated `js.Dynamic` scope; `$content`/`slot()` projection (children evaluate in caller's scope).
- Layouts — **decided**: `layout("name")` leading directive call (override) / `layout(None)` (disable); else nearest `layout.scala`; `slot()` renders the chain.
- `$rest`/SSE — **decided**: `rest` attribute on host invocations; Scala.js-native fetch/`ReadableStream`/`AbortController`. Framework globals are `js.Dynamic`.
- Toolchain — **decided**: `scalapage` is a **shell-script launcher** that downloads scala-cli's **native launcher** for the detected OS/arch via `curl`/`wget` — reusing scala-cli's own bootstrap-launcher mechanism, including the **`-static` Alpine/musl** build and a Windows `.bat`/PowerShell twin (no JVM, no `cs`/coursier command required to start — the end user needs nothing pre-installed, not even scala-cli; works on Linux glibc, Alpine/musl, macOS, and Windows). The scala-cli native binary then fetches/caches a JVM **only if none is detected** (lookup order: `JAVA_HOME` → `java` on `PATH` → fetch via scala-cli's **bundled** coursier), scalac, and the Scala.js linker (zero prerequisites; an installed JVM is always reused, never re-downloaded; JVM-only, no sbt — scala-cli uses coursier *internally*; the user never needs a standalone `cs`); runtime = Scala.js self + snabbdom VDOM; full-page reload for HMR (component HMR deferred); SSR deferred; testing via a JVM headless-browser binding.
- Entry-synthesis wrapper naming — **decided**: the synthesized per-file page module object is named `Page$` (internal; representative name), **not** `$T`. The earlier `object $T extends Page` collided with the `$T` translation proxy; the wrapper is renamed (the proxy keeps the author-facing `$T` name). Rationale: the wrapper is internal/synthesized, the proxy is the documented author surface (ReferenceGuide §i18n); renaming the internal is lower-impact.
- Framework globals (`$T`) — **decided**: `$T` is a `scala.Dynamic` dispatcher (select/apply hooks, peer to `Page`), **not** a plain `js.Dynamic`. A plain `js.Dynamic` literal cannot intercept arbitrary property names or the call syntax; `scala.Dynamic` is the sanctioned mechanism (the same pattern `Page` uses for tags), and a JS-`Proxy`-backed `$T` is rejected (Principle II). `$T` participates in the `js.Dynamic` scope world (reads `$user.lang`, walks `js.Dynamic` maps) but is itself a `scala.Dynamic` proxy.
- Titles — **decided**: `title(label, href?)` is a reserved-name **no-DOM directive** (peer to `layout(...)`), recognized in the runtime Dynamic tag-dispatch hook; it returns a no-DOM sentinel the accumulator skips and writes `scope.$title` as a render-time side effect (last-rendered-wins per scope; does **not** enqueue a re-render). `$titles` is composed **child→root** by walking the scope-parentage link (`$parentScope`) — pulled during render, no signals. A **post-render scheduler step** folds `$titles` into `document.title` (default separator chosen at implementation time; a pluggable fold hook is out of scope for v1). None of this invents a new reactivity primitive; it stays within `js.Dynamic` + the re-execute scheduler.
- Internationalization (i18n) — **decided**: `$T` is a `scala.Dynamic` proxy (see Framework globals). Resolution is **source-major**: for each source in the chain (component → page → layout → global) try tiers exact → base(lang) → default(`$user.lang_default`); advance to the next source only on a total miss; the key string is the terminal fallback. Per-template `i18n"""…"""` and the global `<root>/i18n.yaml` are parsed **build-time on the JVM** (SnakeYAML Engine) and lowered to `js.Dynamic` maps — no YAML library in the browser bundle. A language switch mutates `$user.lang` + `refreshPage()` → shared scheduler → full re-render (no signals).
