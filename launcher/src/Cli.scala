package scalapage.cli

import scalapage.cli.commands.*

/** `scalapage` entry point — parse args, validate flags, ensure the toolchain, dispatch to a command. */
object Cli:
  def main(args: Array[String]): Unit =
    val flags = Flags.parse(args)
    val code = flags.cmd match
      case CommandKind.Init => Init.run(flags)
      case CommandKind.Dev  => Dev.run(flags)
      case CommandKind.Dist => Dist.run(flags)
      case CommandKind.Test => Test.run(flags)
    sys.exit(code)
