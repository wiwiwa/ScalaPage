import scalapage.runtime.*

object LayoutMain:
  def main(args: Array[String]): Unit =
    val page = HelloWorld.render                       // the page host (its rendered tree)
    println("auto-applied AppLayout:")
    println("  " + renderTree(AppLayout(page)))
    println("layout(None) -> bare:")
    println("  " + renderTree(LayoutResolver(None, AppLayout)(page)))

  def renderTree(n: Node): String = n match
    case Node.Tag(name, attrs, kids) =>
      val a = if attrs.isEmpty then "" else " " + attrs.iterator.map { (k, v) => s"""$k="$v"""" }.mkString(" ")
      s"<$name$a>${kids.map(renderTree).mkString}</$name>"
    case Node.Text(s)   => s
    case Node.Raw(html) => html
