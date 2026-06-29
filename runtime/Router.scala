package scalapage.runtime

import scala.scalajs.js

/** File-based router (Architecture §File resolution). Given a request path and an
   *  `exists` predicate (does this `.scala` file exist?), resolve to a page file + the
   *  unmatched segments as `$page.args`. Order: exact -> show.scala -> right-peel -> 404.
   *
   *  Also owns programmatic SPA navigation: `navigateTo` (scheme-blocked) pushes history and
   *  dispatches to the navigate callback `ClientMain` registers. */
object Router:
  /** Registered by `ClientMain` — the client-side re-render on navigation. */
  var onNavigate: js.Function1[String, Unit] = null

  /** Programmatic SPA navigation. Blocks `javascript:`/`vbscript:`/`data:` schemes (security
    * policy owned by feature 016) before pushing history and dispatching. */
  def navigateTo(path: String): Unit =
    val lower = path.toLowerCase
    if lower.startsWith("javascript:") || lower.startsWith("vbscript:") || lower.startsWith("data:") then
      throw new RuntimeException("scalapage: BlockedScheme — navigation blocked for safety")
    js.Dynamic.global.history.pushState(null, "", path)
    if onNavigate != null then onNavigate(path)

  /** @return (resolvedFile, args) — the file path string and the unmatched segments */
  def resolveRoute(path: String, exists: String => Boolean): (String, List[String]) =
    val segs = path.split('/').iterator.filter(_.nonEmpty).toList
    val n = segs.size

    // 1. exact: /s1/.../sN.scala
    val exact = "/" + segs.mkString("/") + ".scala"
    if exists(exact) then return (exact, Nil)

    // 2. directory-index: /s1/.../sN/show.scala
    val show = "/" + segs.mkString("/") + "/show.scala"
    if exists(show) then return (show, Nil)

    // 3. right-peel: k from n-1 down to 1 — candidate /s1/.../sk.scala, args = s(k+1..n)
    for k <- (n - 1 to 1 by -1) do
      val cand = "/" + segs.take(k).mkString("/") + ".scala"
      if exists(cand) then return (cand, segs.drop(k))

    // 4. not-found: /404.scala with ALL segments as args
    ("/404.scala", segs)

