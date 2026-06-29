import scalapage.runtime.*
import scala.scalajs.js

/** M8 toolchain — minimal dev server: GET / -> render the page to HTML and respond.
  *  (A real dev server resolves the route, compiles the page on demand, serves the JS
  *  bundle + live-reload; this proves the HTTP + render-to-HTML path.) */
object ServerMain:
  def main(args: Array[String]): Unit =
    val port = 8089
    val server = NodeHttp.createServer { (req, resp) =>
      val path = req.url.toString
      if path == "/api/data" then
        resp.writeHead(200, js.Dictionary("Content-Type" -> "application/json", "Access-Control-Allow-Origin" -> "*"))
        resp.`end`("""{"name":"Ada","count":7}""")
      else if path == "/" then
        HelloWorld.scope.write("count", 0)
        resp.writeHead(200, js.Dictionary("Content-Type" -> "text/html; charset=utf-8"))
        resp.`end`("<html><body>" + renderTree(HelloWorld.render) + "</body></html>")
      else
        resp.writeHead(404, js.Dictionary("Content-Type" -> "text/plain"))
        resp.`end`(s"no page at $path")
    }
    server.listen(port)
    Console.println(s"scalapage dev server on http://localhost:$port")

  def renderTree(n: Node): String = n match
    case Node.Tag(name, attrs, kids) =>
      val a = if attrs.isEmpty then "" else " " + attrs.iterator.map { (k, v) =>
        s"""$k="${escape(String.valueOf(v))}""""
      }.mkString(" ")
      val inner = kids.map(renderTree).mkString
      if name == "root" then inner   // strip the template-root wrapper for SSR
      else s"<$name$a>$inner</$name>"
    case Node.Text(s)   => escape(s)
    case Node.Raw(html) => html

  private def escape(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
