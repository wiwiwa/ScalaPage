//> using options -language:dynamics
//> using platform scala-js
//> using jsModuleKind CommonJS
package scalapage.runtime

import scala.scalajs.js

abstract class Page extends scala.Dynamic:
  /** Programmatic SPA navigation (`navigateTo("/path")`) — scheme-blocked, history + re-render. */
  def navigateTo(path: String): Unit = scalapage.runtime.Router.navigateTo(path)

  /** `refreshPage()` — force a full re-render of the current page (feature 006 FR-005).
    * Authors call this after mutating shared globals (e.g. `$user.lang = "fr"`) to trigger
    * a re-render. Routes through the same scheduler as scope writes. */
  def refreshPage(): Unit = schedule()

  /** `dispose { … }` — one-time cleanup block (feature 009 contract §6). The closure is stored
    * and executed in reverse order when the scope is disposed (on navigation). Runs even if the
    * author registers nothing (framework cleanup like AbortController/SSE cancel). */
  private val disposeCallbacks: js.Array[() => Unit] = js.Array()
  def dispose(body: => Unit): Unit =
    disposeCallbacks.push(() => body)
    Node.Raw("")
  /** Run all registered dispose callbacks (reverse order). Called by ClientMain on navigation. */
  def runDispose(): Unit =
    disposeCallbacks.reverse.foreach { f => try f() catch case _: Throwable => () }
    disposeCallbacks.clear()

  /** Reset per-render/per-navigation state: `init` re-runs, directives cleared (feature 007 US3). */
  def resetForRender(): Unit =
    pageTitle = ""; pageHref = null; layoutDisabled = false; layoutName = null
    scope.reset()   // note: cssScopeVal NOT reset — avoid re-injecting <style> on every navigation

  /** The page's title (set by the `title(…)` directive during render; read by `ClientMain` to fold
    * into `document.title`). */
  var pageTitle: String = ""

  /** The CSS scope id (set by `css("…")`); `ClientMain` attributes the page root with
    * `data-sp=<id>` so the scoped selectors (`[data-sp="<id>"] …`) match only this template. */
  var cssScopeVal: String = null

  /** `layout(None)` in the body disables the auto-applied layout for this page (renders bare).
    * `layout("name")` selects a named layout (named-registry is a future refinement). */
  var layoutDisabled: Boolean = false
  var layoutName: String = null
  /** Optional href for the title (breadcrumb link target). */
  var pageHref: String = null

  /** Guard-attribute backing — synced from `$user` by `ClientMain` per render. */
  var guardLang: String = "en"
  var guardRoles: js.Array[String] = js.Array()

  /** `css("…")` — declare styles scoped to this template (feature 003, focused impl). Generates a
    * unique `data-sp` scope, rewrites each selector to `[data-sp="<id>"] <selector>`, injects a
    * `<style>` (once), and marks the page root with the scope. Emits no DOM. */
  def css(rules: String, scoped: Boolean = true): Node =
    if !scoped then
      // Global styles — inject without scoping
      val doc = js.Dynamic.global.document
      val style = doc.createElement("style")
      style.innerHTML = rules
      doc.head.appendChild(style)
      Node.Raw("")
    else     if cssScopeVal == null then
      cssScopeVal = "sp-" + rules.hashCode.toHexString
      val scoped = scopeCss(rules, cssScopeVal)
      val doc = js.Dynamic.global.document
      val style = doc.createElement("style")
      style.innerHTML = scoped
      doc.head.appendChild(style)
    Node.Raw("")

  /** Prefix every selector in `rules` with `[data-sp="<id>"]`. A simple splitter (handles
    * `sel { … }` rules and comma-separated selectors; not a full CSS parser). */
  private def scopeCss(rules: String, id: String): String =
    val prefix = s"""[data-sp="$id"]"""
    rules.split("\\}").map(_.trim).filter(_.nonEmpty).map { part =>
      val brace = part.indexOf('{')
      if brace < 0 then part
      else
        val sels = part.substring(0, brace).trim
        val body = part.substring(brace + 1).trim
        val scopedSels = sels.split(",").map(_.trim).filter(_.nonEmpty).map(s => s"$prefix $s").mkString(", ")
        s"$scopedSels { $body }"
    }.mkString("\n")

  /** The page's body (lowered by the `template` macro). Declared on the abstract type so
    * `page.render` resolves as a real member (not Dynamic `selectDynamic`) on a `Page` reference. */
  def render: Node
  val scope: Scope = new Scope(() => schedule())
  var onRerender: () => Unit = () => ()
  @volatile private var dirty = false
  private var rendering = false

  /** scope write: `count = x` -> updateDynamic -> write + schedule */
  def updateDynamic(name: String)(v: Any): Unit =
    scope.write(name, v)   // Scope.write bypasses the schedule while `$init` (feature 007 / R2)

  /** programmatic write (for the spike; same path) */
  def update(name: String, v: Any): Unit =
    scope.write(name, v)

  def selectDynamic(name: String): js.Dynamic =
    if name == "rest" && scalapage.runtime.FormScope.active != null then
      scalapage.runtime.FormScope.active("rest").asInstanceOf[js.Dynamic]
    else scope(name).asInstanceOf[js.Dynamic]  // bare scope read → js.Dynamic (arithmetic via Extensions)

  /** `init { … }` — one-time setup per scope lifetime (feature 007). A runtime self-guard (NOT a
    * macro rewrite): on the first render `scope.$init` is true, so the by-name `body` runs once
    * (its writes bypass the scheduler via [[Scope.write]]) and the flag is cleared; on every
    * later re-render `init` is a cheap no-op. If `body` throws, `$init` is left set (R5). */
  def init(body: => Unit): Unit =
    if scope.inInit then
      body
      scope.endInit()

  /** Convert PascalCase to kebab-case for tag names (feature 002 contract G4). */
  private def kebab(name: String): String =
    val sb = new StringBuilder
    name.foreach { c =>
      if c.isUpper && sb.nonEmpty then sb += '-' 
      sb += c.toLower
    }
    sb.toString

  def applyDynamic(name: String)(args: Any*): Node =                 // positional children
    val kebabed = kebab(name)
    if name == "title" then
      pageTitle = args.headOption.map(String.valueOf).getOrElse("")
      Node.Raw("")
    else if name == "layout" then
      args.headOption match
        case Some(v) if v == None => layoutDisabled = true
        case Some(v: String) => layoutName = v
        case _ => layoutDisabled = true
      Node.Raw("")
    else if name == "raw" then args.collectFirst { case s: String => (Node.Raw(s): Node) }.getOrElse(Node.Tag(kebabed))
    else Node.Tag(kebabed, Map.empty, toKids(args))
  def applyDynamicNamed(name: String)(args: (String, Any)*): Node =  // named attrs
    if name == "form" then return buildForm(args)
    if name == "title" then
      pageTitle = args.collectFirst { case ("label", v) => String.valueOf(v) }
        .orElse(args.headOption.map { case (_, v) => String.valueOf(v) }).getOrElse("")
      pageHref = args.collectFirst { case ("href", v) => String.valueOf(v) }.orNull
      Node.Raw("")
    if name == "layout" then
      args.collectFirst { case ("name", v: String) => v }.foreach(layoutName = _)
      args.collectFirst { case ("name", v) if v == None => () }.foreach(_ => layoutDisabled = true)
      Node.Raw("")
    if name == "raw" then
      return args.collectFirst { case (_, s: String) => (Node.Raw(s): Node) }.getOrElse(Node.Raw(""))
    val kebabed = kebab(name)
    val argMap = args.toMap
    argMap.get("$role").foreach { rv =>
      val needed = String.valueOf(rv).split("[\\s,]+").map(_.trim).filter(_.nonEmpty)
      if !needed.exists(r => guardRoles.indexOf(r) >= 0) then return Node.Raw("")
    }
    argMap.get("$lang").foreach { lv =>
      val langs = String.valueOf(lv).split("[\\s,]+").map(_.trim).filter(_.nonEmpty)
      if !langs.contains(guardLang) then return Node.Raw("")
    }
    val filteredArgs = args.filterNot { (k, _) => k == "$role" || k == "$lang" }
    val attrs = filteredArgs.map { (k, v) =>
      val key = if k == "cls" then "class" else k
      val vv: Any = v match
        case f: Function0[_] => { val g: js.Function0[Unit] = () => { f.apply(); () }; g }  // Scala fn → JS fn for snabbdom
        case f: Function1[_, _] =>                                                        // event handler with the event arg: onclick = (e => …)
          val fn = f.asInstanceOf[Function1[Any, Any]]
          val g: js.Function1[Any, Unit] = (e: Any) => { fn(e); () }
          g
        case other => other
      val safe = if isUrlAttr(key) then sanitizeUrl(key, vv) else vv
      (key, safe)
    }.toMap
    Node.Tag(kebabed, attrs, Nil)

  /** URL-bearing attributes whose values are scheme-sanitized at bind (feature 016). */
  private def isUrlAttr(k: String): Boolean =
    Set("href","src","action","formaction","poster","cite","data","background","xlink:href").contains(k)
  /** Neutralize script-bearing schemes: `javascript:`/`vbscript:` everywhere; `data:` on `href`
    * only (script-bearing context). `data:` images/fonts on `src` pass. */
  private def sanitizeUrl(key: String, v: Any): Any = v match
    case s: String =>
      val lower = s.trim.toLowerCase
      if lower.startsWith("javascript:") || lower.startsWith("vbscript:") then ""
      else if lower.startsWith("data:") && key == "href" then ""
      else s
    case other => other

  /** Per-form isolated scopes (keyed by rest URL) — each form host gets its own `rest` data,
    * independent of other forms on the same page. */
  private val formScopes: js.Dictionary[Scope] = js.Dictionary()

  /** `form(action=…, rest=…, href=…)` host — wires initial-fetch + submit (feature 011/012).
    * Per-host `$rest` isolation: each form's `rest` data lives in its own scope (keyed by rest URL).
    * `FormScope.active` is set here (before children render, via the macro's `pushRcv`-first order)
    * and cleared in `Scope.buildParent`. `selectDynamic("rest")` checks `FormScope.active`. */
  private def buildForm(args: Seq[(String, Any)]): Node.Tag =
    val m = args.toMap
    val action = m.get("action").map(String.valueOf).getOrElse("")
    val restUrl = m.get("rest").map(String.valueOf).orNull
    val href = m.get("href").map(String.valueOf).getOrElse("")
    if action.isEmpty then
      js.Dynamic.global.console.error("scalapage: form missing required `action`")
    if restUrl != null then
      val fs = getOrCreateFormScope(restUrl)
      scalapage.runtime.FormScope.active = fs
      Rest.loadIntoForm(fs, restUrl)
    val onsubmit: js.Function1[Any, Unit] = (e: Any) =>
      val ev = e.asInstanceOf[js.Dynamic]
      ev.preventDefault()
      val formEl = ev.target.asInstanceOf[js.Dynamic]
      val formData = js.Dynamic.newInstance(js.Dynamic.global.FormData)(formEl)
      val submitScope = if restUrl != null then getOrCreateFormScope(restUrl) else scope
      Rest.submit(action, formData, href, submitScope); ()
    val attrs = args.filter { (k, _) => k != "rest" && k != "$role" && k != "$lang" }.map { (k, v) =>
      val key = if k == "cls" then "class" else k
      val safeVal = if isUrlAttr(key) then sanitizeUrl(key, v) else v
      (key, safeVal)
    }.toMap + ("onsubmit" -> onsubmit)
    Node.Tag("form", attrs, Nil)

  private def getOrCreateFormScope(restUrl: String): Scope =
    try formScopes(restUrl)
    catch case _: Throwable =>
      val s = new Scope(() => schedule())
      formScopes(restUrl) = s
      s

  private def toKids(args: Seq[Any]): List[Node] = args.collect {
    case s: String => Node.Text(s)
    case n: Node   => n
    case other     => Node.Text(String.valueOf(other))   // any scope value renders as text
  }.toList

  /** microtask-batched re-execute: writes within one tick collapse to one re-render.
   *  Re-entrancy-safe (rendering guard) + per-scope dirty-bit dedup (Principle III). */
  private def schedule(): Unit =
    if !dirty then
      dirty = true
      js.timers.setTimeout(0):
        if !rendering then
          dirty = false
          rendering = true
          try onRerender() finally rendering = false
