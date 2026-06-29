import scalapage.runtime.*
import scala.scalajs.js

/** M8 testing — minimal declarative runner: render the page to a DOM (jsdom), then assert.
  *  Models the `goto`/`has` actions of the YAML DSL over a real (shimmed) DOM. */
object TestMain:
  var failures = 0
  def has(label: String, haystack: String, needle: String): Unit =
    val ok = haystack.contains(needle)
    if !ok then failures += 1
    println(f"${if ok then "PASS" else "FAIL"}  $label  (has \"$needle\")")

  def main(args: Array[String]): Unit =
    val doc   = js.Dynamic.global.document
    val patch = Snabbdom.init(js.Array())
    val container = doc.getElementById("app")
    var last: js.Any = container
    def renderPage(): Unit = { val v = VNode.from(HelloWorld.render); patch(last, v); last = v }
    def domText(): String = doc.body.textContent.toString

    HelloWorld.scope.write("count", 0)
    renderPage()
    has("initial render shows count=0", domText(), "0")

    HelloWorld.onRerender = () => renderPage()
    HelloWorld.update("count", 42)
    js.timers.setTimeout(50):
      has("after write shows count=42", domText(), "42")
      println(if failures == 0 then "\nALL TESTS PASSED" else s"\n$failures TEST(S) FAILED")
