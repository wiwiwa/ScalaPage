import scalapage.runtime.*
import scala.scalajs.js

/** Full interactive loop: render → real DOM click → snabbdom event listener →
  *  handler → scope write → microtask re-render → snabbdom patches the DOM in place. */
object InteractiveMain:
  def main(args: Array[String]): Unit =
    val doc       = js.Dynamic.global.document
    val patch     = VNode.defaultPatch()
    val container = doc.getElementById("app")
    var last: js.Any = container

    def renderPage(): Unit =
      val vnode = VNode.from(HelloWorld.render)
      patch(last, vnode)
      last = vnode

    HelloWorld.scope.write("count", 0)
    HelloWorld.onRerender = () => renderPage()
    renderPage()
    println("initial:       " + doc.body.textContent)

    doc.querySelector("button").click()
    js.timers.setTimeout(50):
      println("after 1 click: " + js.Dynamic.global.document.body.textContent)
      js.Dynamic.global.document.querySelector("button").click()
      js.timers.setTimeout(50):
        println("after 2 clicks: " + js.Dynamic.global.document.body.textContent)
