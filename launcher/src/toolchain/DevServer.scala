package scalapage.cli.toolchain

import com.sun.net.httpserver.{HttpExchange, HttpServer}
import java.io.{File, InputStream, OutputStream}
import java.net.{InetSocketAddress, URI}
import java.nio.file.{FileSystems, Files, StandardWatchEventKinds}
import java.util.concurrent.Executors
import scala.collection.mutable
import scala.jdk.CollectionConverters.*

/** `scalapage dev` — development server. Compiles `<root>/page.scala` to a fast-link browser bundle,
  * serves it (HTML shell + bundle + vendored snabbdom), watches the page source, and on change
  * recompiles and signals connected browsers to full-page-reload via an SSE `/__live` channel.
  *
  * JVM-only (com.sun.net.httpserver + java.nio.file.WatchService); optional `--api` proxy and
  * `--static` assets dir. v1 is full-page reload (component HMR deferred). */
object DevServer:
  private val liveClients: mutable.Set[OutputStream] = mutable.Set.empty

  def start(root: File, port: Int, api: Option[String], static: Option[File]): Int =
    val workDir = new File(root, "scalapage-dev-work")
    Console.err.println(s"scalapage: initial compile (fast)...")
    val bundleRef = Array[Option[File]](compileOrReport(root, workDir))

    val server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0)
    server.setExecutor(Executors.newCachedThreadPool())
    server.createContext("/", (ex: HttpExchange) => handle(ex, workDir, bundleRef, api, static))
    server.start()
    Console.err.println(s"scalapage dev on http://localhost:$port  (Ctrl-C to stop)")
    Console.err.println(s"  watching ${root.getCanonicalPath} for changes (full-page reload)")
    watchLoop(root, workDir, bundleRef)
    0 // unreachable — watchLoop blocks forever

  /** Watch the root dir tree recursively; on any `.scala` change, debounce, recompile, signal reload. */
  private def watchLoop(root: File, workDir: File, bundleRef: Array[Option[File]]): Unit =
    val ws = FileSystems.getDefault.newWatchService()
    def registerAll(dir: File): Unit =
      dir.toPath.register(ws, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_CREATE)
      Option(dir.listFiles(_.isDirectory)).getOrElse(Array.empty[File])
        .filter(d => !d.getName.startsWith(".") && !d.getName.startsWith("scalapage-") &&
                     d.getName != "dist" && d.getName != "target" && d.getName != "node_modules" &&
                     d.getName != "scaffolds" && d.getName != "components" && d.getName != "layouts" &&
                     !d.getName.endsWith("-work") && d.getName != ".scala-build")
        .foreach(registerAll)
    registerAll(root)
    var lastFire = 0L
    while true do
      val key = ws.take()
      val changed = key.pollEvents().asScala.exists(e =>
        new File(root, e.context().toString).getName.endsWith(".scala"))
      key.reset()
      if changed then
        val now = System.currentTimeMillis()
        if now - lastFire > 200 then
          Thread.sleep(150) // collapse editor atomic-save bursts
          lastFire = System.currentTimeMillis()
          Console.err.println(s"scalapage: source changed — recompiling...")
          compileOrReport(root, workDir) match
            case Some(b) =>
              bundleRef(0) = Some(b)
              Console.err.println("scalapage: reloaded")
              broadcast("reload")
            case None =>
              Console.err.println("scalapage: compile failed (see above); browser keeps last good render")

  private def compileOrReport(root: File, workDir: File): Option[File] =
    CompilePipeline.compileProject(root, workDir, "fast") match
      case Right(b) => Some(b)
      case Left(msg) =>
        Console.err.println(s"scalapage: $msg")
        None

  private def handle(ex: HttpExchange, workDir: File, bundleRef: Array[Option[File]],
                     api: Option[String], static: Option[File]): Unit =
    val path = ex.getRequestURI.getPath
    try path match
      case "/bundle.js"          => bundleRef(0) match
        case Some(b) => sendFile(ex, b, "application/javascript")
        case None    => sendText(ex, 503, "// scalapage: bundle not ready (compile failed)")
      case "/snabbdom.global.js" => sendFile(ex, Assets.snabbdomGlobal, "application/javascript")
      case "/__live"             => openSse(ex)
      case p if p.startsWith("/api/") && api.isDefined => proxy(ex, api.get, p)
      case p if static.isDefined && resolveStatic(static.get, p).isDefined =>
        sendFile(ex, resolveStatic(static.get, p).get, mimeOf(p))
      case _ => sendHtml(ex, Assets.htmlShell("/bundle.js", "/snabbdom.global.js", dev = true)) // SPA fallback — absolute paths so deep links resolve
    catch
      case e: Throwable =>
        Console.err.println(s"scalapage: handler error on $path: ${e.getMessage}")
        try sendText(ex, 500, e.getMessage) catch case _ => ()

  private def resolveStatic(dir: File, path: String): Option[File] =
    val rel = path.stripPrefix("/")
    val f = new File(dir, rel)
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
    ex.getResponseHeaders.set("Content-Type", ct)
    ex.sendResponseHeaders(if code <= 0 then 502 else code, bytes.length.toLong)
    val out = ex.getResponseBody
    out.write(bytes); out.close()

  private def openSse(ex: HttpExchange): Unit =
    ex.getResponseHeaders.set("Content-Type", "text/event-stream")
    ex.getResponseHeaders.set("Cache-Control", "no-cache")
    ex.getResponseHeaders.set("Connection", "keep-alive")
    ex.sendResponseHeaders(200, 0L)
    val out = ex.getResponseBody
    def emit(s: String): Unit = out.synchronized { out.write(s.getBytes("UTF-8")); out.flush() }
    emit("retry: 1000\n\n")
    liveClients.synchronized { liveClients += out }
    try
      while true do
        Thread.sleep(15000)
        emit(": ping\n\n")
    catch case _: java.io.IOException => ()
    finally liveClients.synchronized { liveClients -= out }

  private def broadcast(event: String): Unit =
    val payload = s"event: $event\ndata: \n\n".getBytes("UTF-8")
    liveClients.synchronized { liveClients.toList }.foreach { out =>
      try out.synchronized { out.write(payload); out.flush() }
      catch case _: java.io.IOException => liveClients.synchronized { liveClients -= out }
    }

  private def sendHtml(ex: HttpExchange, html: String): Unit =
    sendBytes(ex, 200, html.getBytes("UTF-8"), "text/html; charset=utf-8")
  private def sendText(ex: HttpExchange, code: Int, msg: String): Unit =
    sendBytes(ex, code, msg.getBytes("UTF-8"), "text/plain; charset=utf-8")
  private def sendFile(ex: HttpExchange, f: File, mime: String): Unit =
    sendBytes(ex, 200, Files.readAllBytes(f.toPath), mime)

  private def sendBytes(ex: HttpExchange, code: Int, body: Array[Byte], mime: String): Unit =
    ex.getResponseHeaders.set("Content-Type", mime)
    ex.sendResponseHeaders(code, body.length.toLong)
    val out = ex.getResponseBody
    out.write(body); out.close()

  private def mimeOf(path: String): String =
    if path.endsWith(".js") then "application/javascript"
    else if path.endsWith(".css") then "text/css"
    else if path.endsWith(".html") then "text/html; charset=utf-8"
    else if path.endsWith(".png") then "image/png"
    else if path.endsWith(".svg") then "image/svg+xml"
    else "application/octet-stream"
