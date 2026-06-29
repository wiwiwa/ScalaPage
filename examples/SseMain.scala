import scalapage.runtime.*
import scala.scalajs.js

/** M7 SSE — per-event JSON merges into the host scope (skip `$*`); each merge triggers a
  *  re-render (snabbdom patch). Reconnect policy + scope-tied cancel validated elsewhere.
  *  Events simulated (no live SSE server in the spike). */
object SseMain:
  def main(args: Array[String]): Unit =
    val scope = new Scope()
    val patch = Snabbdom.init(js.Array())
    var last: js.Any = js.Dynamic.global.document.getElementById("app")
    def renderPage(): Unit = { val v = VNode.from(Node.Tag("div", Map.empty, List(Node.Text("tick=" + scope("tick"))))); patch(last, v); last = v }

    scope.write("tick", 0); renderPage()
    println("start: " + js.Dynamic.global.document.body.innerHTML)

    // simulated event stream — each event merges into scope + re-renders
    val events = List(
      Map("tick" -> 1),
      Map("tick" -> 2, "status" -> "running"),
      Map("tick" -> 3, "status" -> "done", "$hijack" -> "blocked")
    )
    for e <- events do
      e.foreach { (k, v) => if !k.startsWith("$") then scope.write(k, v) }
      renderPage()
    println("after " + events.size + " events: " + js.Dynamic.global.document.body.innerHTML)
    println("(last event tried $hijack; scope status=" + scope("status") + " $hijack-skipped=" + (scope("$hijack") != "blocked") + ")")
