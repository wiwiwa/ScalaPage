import scalapage.runtime.*
import scala.scalajs.js

object Main:
  def main(args: Array[String]): Unit =
    val page = HelloWorld
    def show(tag: String): Unit = println(s"$tag: ${renderTree(page.render)}")
    page.onRerender = () => show("RE-RENDER")
    page.scope.write("count", 0)
    show("INITIAL")                       // count = 0
    page.update("count", 1)               // schedule a rerender
    page.update("count", 2)               // batched — same tick, dirty already set
    page.update("count", 3)               // batched again
    // keep Node alive so the queued setTimeout(0) rerender fires before exit
    js.timers.setTimeout(50)(())

  def renderTree(n: Node): String = n match
    case Node.Tag(name, attrs, kids) =>
      val a = if attrs.isEmpty then "" else " " + attrs.iterator.map { (k, v) => s"""$k="$v"""" }.mkString(" ")
      s"<$name$a>${kids.map(renderTree).mkString}</$name>"
    case Node.Text(s)   => escape(s)
    case Node.Raw(html) => html

  def escape(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
