import scalapage.runtime.*
import scala.scalajs.js

/** M2 full — snabbdom DOM patching. globals (document/window) are set by the domshim
  *  preload in dev/test; production uses the real browser DOM. */
object DomMain:
  def main(args: Array[String]): Unit =
    val doc        = js.Dynamic.global.document
    val patch      = Snabbdom.init(js.Array())
    val container  = doc.getElementById("app")
    var last: js.Any = container

    def renderPage(): Unit =
      val vnode = VNode.from(HelloWorld.render)
      patch(last, vnode)
      last = vnode

    HelloWorld.scope.write("count", 0)
    renderPage()
    println("INITIAL DOM : " + doc.body.innerHTML)

    HelloWorld.onRerender = () => renderPage()
    HelloWorld.update("count", 7)            // write -> microtask re-render -> snabbdom patch
    js.timers.setTimeout(50):
      println("AFTER WRITE : " + doc.body.innerHTML)
