package scalapage.cli.commands

import scalapage.cli.{ExitCodes, Flags, Toolchain}
import java.io.{File, FileOutputStream}
import scala.io.Source

/** `scalapage init [dir]` — scaffold a starter project (page + layout + test) into `dir`
  * (default: the current directory). Refuses a non-empty existing target (no silent overwrite).
  * The scaffold templates ship as classpath resources (project.scala `resourceDir "scaffolds"`). */
object Init:
  private val Artifacts: List[(String, String)] = List(
    "page.scala"   -> "/page.scala",
    "layout.scala" -> "/layout.scala",
    "home.test.yaml" -> "/home.test.yaml"
  )

  def run(flags: Flags): Int =
    val dir = new File(flags.positional.headOption.getOrElse(".")).getAbsoluteFile
    if !dir.exists() && !dir.mkdirs() then
      ExitCodes.die(ExitCodes.GenericFailure, s"cannot create directory '$dir'")
    if !dir.isDirectory then
      ExitCodes.die(ExitCodes.GenericFailure, s"'$dir' is not a directory")
    if dir.list().nonEmpty then
      ExitCodes.die(ExitCodes.GenericFailure,
        s"target directory '${dir.getCanonicalPath}' is not empty (refusing to overwrite); use an empty or new path")

    for (outName, res) <- Artifacts do write(new File(dir, outName), readResource(res))

    println(s"Scaffolded ScalaPage starter project into ${dir.getCanonicalPath}")
    println("  page.scala    starter page (code-is-template)")
    println("  layout.scala  auto-applied layout")
    println("  home.test.yaml  starter browser test")
    println("Next: scalapage dev --root=" + dir.getCanonicalPath)
    ExitCodes.Success

  private def readResource(path: String): String =
    val stream = Option(getClass.getResourceAsStream(path))
      .getOrElse(ExitCodes.die(ExitCodes.GenericFailure, s"internal error: scaffold resource '$path' is missing"))
    val s = scala.io.Source.fromInputStream(stream)(scala.io.Codec.UTF8)
    try s.mkString finally s.close()

  private def write(f: File, content: String): Unit =
    val fos = new FileOutputStream(f)
    try fos.write(content.getBytes("UTF-8")) finally fos.close()
