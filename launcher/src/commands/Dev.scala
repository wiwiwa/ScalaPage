package scalapage.cli.commands

import scalapage.cli.{ExitCodes, Flags, Toolchain}
import scalapage.cli.toolchain.DevServer
import java.io.File

/** `scalapage dev` — long-running dev server: serve pages + full-page-reload live reload + optional
  * API proxy / static assets. Long-running; exits non-zero only on listen failure or toolchain
  * bootstrap failure. */
object Dev:
  def run(flags: Flags): Int =
    val tc = Toolchain.ensureToolchain()
    if tc != ExitCodes.Success then return tc
    val root = new File(flags.root).getCanonicalFile
    val port = flags.port.getOrElse(8000)
    val static = flags.static.map(s => new File(s))
    DevServer.start(root, port, flags.api, static)
