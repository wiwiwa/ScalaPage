package scalapage.runtime

trait Node:
  /** Base apply so `.apply(block)` is valid on any Node reference — enables `tag(): <children>`
    * (empty-parens form). Node.Tag overrides to accumulate children; Text/Raw return themselves. */
  def apply(more: Any*): Node = this
object Node:
  case class Text(s: String) extends Node
  case class Raw(html: String) extends Node
  case class Tag(name: String, attrs: Map[String, Any] = Map.empty, children: List[Node] = Nil) extends Node:
    /** trailing `(children)` and `:` child-block forms route through here */
    override def apply(more: Any*): Node = copy(children = children ++ more.collect {
      case s: String => Text(s)
      case n: Node   => n
    }.toList)
