package scalapage.cli.commands

import scalapage.cli.{ExitCodes, Flags, Toolchain}
import scalapage.cli.toolchain.ProductionBuild
import java.io.File

/** `scalapage dist` — production build: compile + optimized link (fullLinkJS) → write a static,
  * browser-loadable bundle to `--out` (default `./dist`). */
object Dist:
  def run(flags: Flags): Int =
    val tc = Toolchain.ensureToolchain()
    if tc != ExitCodes.Success then return tc
    val root = new File(flags.root).getCanonicalFile
    val out = new File(flags.out.getOrElse("./dist"))
    ProductionBuild.run(root, out)
