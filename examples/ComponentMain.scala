import scalapage.runtime.*

/** M6 components — validates the mechanism at the runtime level:
  *  - isolated scope per instance (props merge)
  *  - content projection (slot renders caller's children in the CALLER's context)
  *  - `$key`: instance state follows the logical key, not list position */
object ComponentMain:
  def main(args: Array[String]): Unit =

    // (1) A component: isolated scope seeded with props; slot renders caller's content.
    def userCard(props: (String, Any)*)(slot: => Node): Node =
      val s = new Scope()                 // isolated per-instance state
      props.foreach { (k, v) => s.write(k, v) }
      Node.Tag("div", Map("class" -> "card"), List(
        Node.Tag("h2", Map.empty, List(Node.Text(String.valueOf(s("name"))))),  // reads its own scope
        slot                            // caller's children — evaluated in caller's context
      ))

    val callerCount = 42                  // lives in the CALLER's scope, not the component's
    val card = userCard("name" -> "Ada") {            // caller's content block:
      Node.Tag("p", Map.empty, List(Node.Text(s"extra $callerCount")))   // binds caller state
    }
    println("component + projection: " + renderTree(card))

    // (2) $key: state follows the key, not the position. Reorder; each instance keeps its state.
    val stateByKey = scala.collection.mutable.Map("a" -> 0, "b" -> 0, "c" -> 0)
    def renderList(order: List[String]): Node =
      Node.Tag("ul", Map.empty, order.map { key =>
        stateByKey(key) = stateByKey(key) + 1            // per-render instance work
        Node.Tag("li", Map("key" -> key), List(Node.Text(s"$key=${stateByKey(key)}")))
      })
    println("keyed list (a,b,c):    " + renderTree(renderList(List("a", "b", "c"))))
    println("keyed list (c,a,b):    " + renderTree(renderList(List("c", "a", "b"))))

  def renderTree(n: Node): String = n match
    case Node.Tag(name, attrs, kids) =>
      val a = if attrs.isEmpty then "" else " " + attrs.iterator.map { (k, v) => s"""$k="$v"""" }.mkString(" ")
      s"<$name$a>${kids.map(renderTree).mkString}</$name>"
    case Node.Text(s) => s
    case Node.Raw(h) => h
