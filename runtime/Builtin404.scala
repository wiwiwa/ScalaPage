package scalapage.runtime

/** Minimal built-in not-found page used when no `/404.scala` is present (contracts/routing.md §4). */
object Builtin404 extends Page:
  def render: Node = Node.Tag("div", Map("class" -> "__scalapage_404"),
    List(Node.Tag("h1", Map.empty, List(Node.Text("404 — Not Found")))))
