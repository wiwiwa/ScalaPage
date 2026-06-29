package scalapage.cli.testing

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import java.io.{File, InputStream}
import java.net.{InetSocketAddress, URI}
import java.nio.file.Files
import java.util.concurrent.Executors
import scala.util.Using
import scalapage.cli.toolchain.{Assets, CompilePipeline}

/** Compiles `<root>/page.scala` (fast link) and serves it on an ephemeral port for the duration of
  * a `scalapage test` run. SPA-fallback: every non-asset path returns the HTML shell so that a
  * `goto: /anything` loads the app (client-side routing then handles the path). Optional `--api`
  * proxy and `--static` assets mirror `dev`. JVM-only (com.sun.net.httpserver). */
object TestServe:
  /** Compile + serve. Returns the base URI to point the browser at and a `stop` to release the port. */
  def start(root: File, api: Option[String], static: Option[File]): (String, () => Unit) =
    val workDir = new File(root, "scalapage-test-work")
    val bundle = CompilePipeline.compileProject(root, workDir, "fast") match
      case Right(b) => b
      case Left(msg) => sys.error(s"scalapage: $msg")

    val server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
    val executor = Executors.newCachedThreadPool()
    server.setExecutor(executor)
    server.createContext("/", (ex: HttpExchange) => handle(ex, bundle, api, static))
    server.start()
    val port = server.getAddress.getPort
    (s"http://localhost:$port", () => { server.stop(0); executor.shutdown() })

  private def handle(ex: HttpExchange, bundle: File, api: Option[String], static: Option[File]): Unit =
    val path = ex.getRequestURI.getPath
    try path match
      case "/bundle.js"          => sendFile(ex, bundle, "application/javascript")
      case "/snabbdom.global.js" => sendFile(ex, Assets.snabbdomGlobal, "application/javascript")
      case p if p.startsWith("/api/") && api.isDefined => proxy(ex, api.get, p)
      case p if static.isDefined && resolveStatic(static.get, p).isDefined =>
        sendFile(ex, resolveStatic(static.get, p).get, mimeOf(p))
      case _ => sendBytes(ex, 200,
        Assets.htmlShell("/bundle.js", "/snabbdom.global.js", dev = false).getBytes("UTF-8"),
        "text/html; charset=utf-8") // SPA fallback — load the app, let client routing handle the path
    catch
      case e: Throwable =>
        Console.err.println(s"scalapage: test-serve error on $path: ${e.getMessage}")
        try sendBytes(ex, 500, e.getMessage.getBytes("UTF-8"), "text/plain") catch case _ => ()

  private def resolveStatic(dir: File, path: String): Option[File] =
    val f = new File(dir, path.stripPrefix("/"))
    if f.isFile && f.toPath.startsWith(dir.toPath) then Some(f) else None

  private def proxy(ex: HttpExchange, apiBase: String, path: String): Unit =
    val query = ex.getRequestURI.getRawQuery
    val fullPath = path.stripPrefix("/") + (if query != null then "?" + query else "")
    val target = URI(apiBase).resolve(fullPath).toURL
    val conn = target.openConnection().asInstanceOf[java.net.HttpURLConnection]
    conn.setRequestMethod(ex.getRequestMethod)
    val code = try conn.getResponseCode catch case _: Exception => 502
    val in: InputStream = if code > 0 && code < 400 then conn.getInputStream else conn.getErrorStream
    val bytes = if in != null then in.readAllBytes() else Array.emptyByteArray
    val ct = try conn.getContentType catch case _: Exception => "application/octet-stream"
    sendBytes(ex, if code <= 0 then 502 else code, bytes, ct)

  private def sendFile(ex: HttpExchange, f: File, mime: String): Unit =
    sendBytes(ex, 200, Files.readAllBytes(f.toPath), mime)
  private def sendBytes(ex: HttpExchange, code: Int, body: Array[Byte], mime: String): Unit =
    ex.getResponseHeaders.set("Content-Type", mime)
    ex.sendResponseHeaders(code, body.length.toLong)
    Using.resource(ex.getResponseBody)(_.write(body))

  private def mimeOf(path: String): String =
    if path.endsWith(".js") then "application/javascript"
    else if path.endsWith(".css") then "text/css"
    else if path.endsWith(".html") then "text/html; charset=utf-8"
    else if path.endsWith(".png") then "image/png"
    else if path.endsWith(".svg") then "image/svg+xml"
    else "application/octet-stream"
end TestServe
