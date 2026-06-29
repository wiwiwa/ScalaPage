import scalapage.runtime.*

/** M6/7 lifecycle — `init { … }` self-guards via a per-scope flag: runs its closure once
  *  on first render, never on re-renders; re-runs only when the scope is recreated. */
class TestInitPage extends Page:
  var initCount = 0
  private var inited = false
  def init(): Unit = { initCount += 1; scope.write("count", 0); scope.write("filter", "all") }
  /** runtime calls this before a render; idempotent within a scope lifetime */
  def doInit(): Unit = if !inited then { init(); inited = true }

object InitMain:
  def main(args: Array[String]): Unit =
    val p = TestInitPage()
    p.doInit(); p.doInit(); p.doInit()        // simulate render + 2 re-renders
    println(s"init ran ${p.initCount} time(s) (expect 1)")
    println(s"defaults set once: count=${p.scope("count")} filter=${p.scope("filter")}")

    // a fresh scope (new page instance) re-runs init
    val p2 = TestInitPage()
    p2.doInit()
    println(s"new instance re-runs init: total across both = ${p.initCount + p2.initCount} (expect 2)")
