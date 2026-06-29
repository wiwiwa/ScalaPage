package scalapage.cli.toolchain

import java.io.File

/** `scalapage dist` — production build. Compiles every page under `root` to an optimized
  * (fullLinkJS) browser bundle and writes a self-contained, statically-hostable output to `--out`:
  * `index.html`, `bundle.js`, and the vendored `snabbdom.global.js`. */
object ProductionBuild:
  def run(root: File, out: File): Int =
    val parent = Option(out.getParentFile).getOrElse(new File("."))
    val workDir = new File(parent, s"${out.getName}-work")
    Console.err.println(s"scalapage: compiling project under ${root.getName} (release/fullLinkJS)...")
    CompilePipeline.compileProject(root, workDir, "release") match
      case Left(msg) =>
        Console.err.println(s"scalapage: $msg")
        1
      case Right(bundle) =>
        out.mkdirs()
        Assets.copyTo(bundle, new File(out, "bundle.js"))
        Assets.copyTo(Assets.snabbdomGlobal, new File(out, "snabbdom.global.js"))
        Assets.write(new File(out, "index.html"),
          Assets.htmlShell(bundleHref = "bundle.js", snabbdomHref = "snabbdom.global.js", dev = false))
        Console.err.println(s"scalapage: wrote optimized bundle to ${out.getCanonicalPath}")
        Console.err.println(s"  ${out.getName}/index.html  ${out.getName}/bundle.js  ${out.getName}/snabbdom.global.js")
        delete(workDir)
        0

  private def delete(f: File): Unit =
    if f.isDirectory then Option(f.listFiles).getOrElse(Array.empty[File]).foreach(delete)
    if f.exists() then f.delete()
