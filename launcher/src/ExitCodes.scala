package scalapage.cli

/** Exit-code contract (contracts/cli-command-schema.md §Exit-code contract).
  *
  *   0 — success (for `test`: all selected tests passed)
  *   1 — generic failure (compile/link, assertion, write)
  *   2 — argument/flag error
  *   3 — toolchain bootstrap failure (scala-cli / scalac / linker could not be obtained)
  */
object ExitCodes:
  val Success: Int = 0
  val GenericFailure: Int = 1
  val ArgError: Int = 2
  val ToolchainFailure: Int = 3

  /** Print `scalapage: <msg>` to stderr and exit with `code`. */
  def die(code: Int, msg: String): Nothing =
    Console.err.println(s"scalapage: $msg")
    sys.exit(code)
