import scalapage.runtime.*
import scala.scalajs.js

/** M7 real fetch — GET /api/data from the dev server, JSON-parse, merge into scope
  *  (skipping `$*`), and render. */
object FetchMain:
  def main(args: Array[String]): Unit =
    val doc   = js.Dynamic.global.document
    val patch = Snabbdom.init(js.Array())
    val container = doc.getElementById("app")
    var last: js.Any = container
    def renderPage(): Unit = { val v = VNode.from(HelloWorld.render); patch(last, v); last = v }

    HelloWorld.scope.write("name", "(loading)")
    renderPage()
    println("before fetch: " + doc.body.innerHTML)

    // real fetch -> json -> merge into scope (skip $*) -> re-render
    js.Dynamic.global.fetch("http://localhost:8089/api/data")
      .`then`((resp: js.Dynamic) => resp.json())
      .`then`((data: js.Dynamic) => {
        val keys = js.Object.keys(data.asInstanceOf[js.Object])
        for i <- 0 until keys.length do
          val k = keys(i)
          if !k.startsWith("$") then HelloWorld.scope.write(k, data.selectDynamic(k))
        renderPage()
        println("after fetch : " + js.Dynamic.global.document.body.innerHTML)
        null
      })
      .`catch`((e: js.Any) => { println("fetch error: " + e); null })

    js.timers.setTimeout(2000)(())   // keep Node alive for the async fetch
