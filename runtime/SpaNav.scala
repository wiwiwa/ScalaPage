package scalapage.runtime

import scala.scalajs.js

/** SPA navigation — intercepts eligible same-origin `<a>` clicks and performs client-side
  * navigation (history.pushState + re-render) instead of a full reload. Excluded clicks (hash-only,
  * new-tab target, modifier key, cross-origin, prior `preventDefault`, blocked scheme) fall through
  * to the browser default. (feature 015; scheme-blocking policy owned by feature 016.) */
object SpaNav:
  /** Inspect a click `event`; if it targets an eligible same-origin anchor, preventDefault and
    * `goto` the resolved pathname. Otherwise do nothing (browser default applies). */
  def maybeIntercept(e: js.Dynamic, goto: String => Unit): Unit =
    val anchor = findAnchor(e.target)
    if anchor == null then return
    val href = String.valueOf(anchor.href)
    if href == "null" || href.isEmpty || href.startsWith("#") then return
    if e.defaultPrevented.asInstanceOf[Boolean] then return
    if e.ctrlKey.asInstanceOf[Boolean] || e.metaKey.asInstanceOf[Boolean] ||
       e.shiftKey.asInstanceOf[Boolean] || e.altKey.asInstanceOf[Boolean] then return
    val tgt = String.valueOf(anchor.target)
    if tgt == "_blank" || tgt == "_parent" || tgt == "_top" then return
    val origin = js.Dynamic.global.location.origin.toString
    if !href.startsWith(origin) then return
    val lower = href.toLowerCase
    if lower.startsWith("javascript:") || lower.startsWith("vbscript:") || lower.startsWith("data:") then return
    // eligible — SPA navigate
    e.preventDefault()
    js.Dynamic.global.history.pushState(null, "", href)
    goto(js.Dynamic.global.location.pathname.toString)

  private def findAnchor(el0: js.Dynamic): js.Dynamic =
    var el = el0
    while el != null && js.typeOf(el) != "undefined" do
      val tag = try el.tagName.asInstanceOf[String] catch case _ => null
      if tag != null && tag.toLowerCase == "a" then return el
      el = try el.parentNode.asInstanceOf[js.Dynamic] catch case _ => null
    null
end SpaNav
