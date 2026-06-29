package scalapage.cli.toolchain

import scala.sys.process.*
import java.io.File

/** Resolve the scala-cli binary and run it as a subprocess. The `scalapage` shell launcher exports
  * `SCALA_CLI` (the resolved binary) and `SCALAPAGE_HOME` (the repo root, where `runtime/` + `macro/`
  * live) before running the launcher JVM, so the page compile pipeline can find both. */
object ScalaCli:
  def binary(): String =
    sys.env.get("SCALA_CLI").filter(isExec)
      .orElse(onPath("scala-cli"))
      .orElse(coursierAux)
      .getOrElse(sys.error("scalapage: scala-cli not found (SCALA_CLI unset, not on PATH, no coursier aux)"))

  def home(): File =
    sys.env.get("SCALAPAGE_HOME").map(new File(_))
      .getOrElse(new File(System.getProperty("user.dir")))

  /** Run scala-cli; returns exit code. Streams stdout/stderr to the console. */
  def run(args: String*): Int =
    val cmd = binary() +: args
    cmd.!

  private def isExec(s: String): Boolean =
    try new File(s).canExecute catch case _: Exception => false

  private def onPath(name: String): Option[String] =
    try
      val r = Seq("sh", "-c", s"command -v $name").!!
      val s = r.trim
      if s.nonEmpty then Some(s) else None
    catch case _: Exception => None

  private def coursierAux: Option[String] =
    val f = new File(System.getProperty("user.home") + "/.local/share/coursier/bin/.scala-cli.aux")
    if f.canExecute then Some(f.getAbsolutePath) else None
