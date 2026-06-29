import scalapage.runtime.*

/** M5/M8 routing integration — the dev server resolves a URL via `Router` to a page file,
  *  then renders the registered page (args surface as `$page.args`). Models the
  *  compile-on-request path: real dev server preprocesses+compiles the file on demand. */
object RouteMain:
  // page registry: resolved file -> renderer that takes the route args
  val registry: Map[String, List[String] => Node] = Map(
    "/index.scala" -> (args => Node.Tag("h1", Map.empty, List(Node.Text("Index page")))),
    "/about.scala"  -> (args => Node.Tag("h1", Map.empty, List(Node.Text(s"About page (args=${args.mkString(",")})")))),
    "/user.scala"   -> (args => Node.Tag("h1", Map.empty, List(Node.Text(s"User page (args=${args.mkString(",")})")))),
    "/404.scala"    -> (args => Node.Tag("h1", Map.empty, List(Node.Text(s"Not found (args=${args.mkString(",")})"))))
  )
  val exists: String => Boolean = registry.keySet

  def handle(url: String): Node =
    val (file, args) = Router.resolveRoute(url, exists)
    registry.getOrElse(file, registry("/404.scala"))(args)

  def main(args: Array[String]): Unit =
    def renderTree(n: Node): String = n match
      case Node.Tag(name, _, kids) => s"<$name>${kids.map(renderTree).mkString}</$name>"
      case Node.Text(s) => s
      case Node.Raw(h) => h
    for url <- Seq("/index", "/about", "/user/1/edit", "/nope") do
      println(f"$url%-16s -> ${renderTree(handle(url))}")
