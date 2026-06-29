package scalapage.cli.toolchain

import java.io.{File, FileOutputStream}
import scala.io.Source

/** Static assets the dev server / dist output ship: the vendored browser-global snabbdom build and
 *  the HTML shell that loads snabbdom + the page bundle. */
object Assets:
  /** The vendored snabbdom global build (produced once via esbuild; a static asset ever after). */
  def snabbdomGlobal: File =
    val f = new File(ScalaCli.home(), "launcher/assets/snabbdom.global.js")
    if !f.isFile then sys.error(s"scalapage: vendored snabbdom global not found at $f")
    f

  /** HTML shell. `dev = true` injects an EventSource that full-page-reloads on a `reload` event. */
  def htmlShell(bundleHref: String, snabbdomHref: String, dev: Boolean): String =
    val reload =
      if dev then
        """<script>
          |  var es = new EventSource('/__live');
          |  es.addEventListener('reload', function(){ location.reload(); });
          |</script>
          |""".stripMargin
      else ""
    s"""<!DOCTYPE html>
       |<html>
       |<head><meta charset="utf-8"><title>ScalaPage</title></head>
       |<body>
       |$reload<script src="$snabbdomHref"></script>
       |<script src="$bundleHref"></script>
       |</body>
       |</html>
       |""".stripMargin

  def copyTo(src: File, dst: File): Unit =
    val in = Source.fromFile(src)(scala.io.Codec.UTF8)
    val out = new FileOutputStream(dst)
    try out.write(in.mkString.getBytes("UTF-8")) finally { in.close(); out.close() }

  def write(f: File, content: String): Unit =
    val out = new FileOutputStream(f)
    try out.write(content.getBytes("UTF-8")) finally out.close()
