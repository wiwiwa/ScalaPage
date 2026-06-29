package scalapage.cli

import java.io.File

/** Thin toolchain helper. The CLI delegates compile/link to feature 017 (Toolchain); this object
  * owns only the JVM-detection half of the bootstrap contract (contracts/cli-command-schema.md
  * §Runtime prerequisites): an installed JVM is reused (`JAVA_HOME` → `java` on `PATH`), and a JVM
  * is fetched by scala-cli's bundled coursier only when neither is found. */
object Toolchain:
  def detectJvm(): Option[String] =
    sys.env.get("JAVA_HOME").flatMap { home =>
      val j = new File(home, "bin/java")
      if j.isFile && j.canExecute then Some(j.getAbsolutePath) else None
    }.orElse(probePathJava())

  private def probePathJava(): Option[String] =
    try
      val p = new ProcessBuilder("java", "-version").redirectErrorStream(true).start()
      val ok = p.waitFor() == 0
      p.getInputStream().close()
      p.getOutputStream().close()
      p.getErrorStream().close()
      if ok then Some("java") else None
    catch case _: Exception => None

  /** Ensure the toolchain is usable before dispatching a command that needs it.
    * An installed JVM is reused if present; otherwise scala-cli's bundled coursier will fetch one
    * on first compile (handled by the shell launcher / scala-cli itself). */
  def ensureToolchain(): Int =
    if detectJvm().isEmpty then
      Console.err.println(
        "scalapage: no JVM found via JAVA_HOME or PATH; scala-cli will fetch one on first compile")
    ExitCodes.Success
