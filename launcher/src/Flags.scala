package scalapage.cli

/** The four top-level commands (contracts/cli-command-schema.md §Commands). */
enum CommandKind:
  case Init, Dev, Dist, Test

object CommandKind:
  def from(s: String): Option[CommandKind] = s match
    case "init" => Some(Init)
    case "dev"  => Some(Dev)
    case "dist" => Some(Dist)
    case "test" => Some(Test)
    case _      => None

enum FlagKind:
  case Path, Port, Url

case class FlagDef(name: String, kind: FlagKind)

/** Parsed command + flags. Fields are present only where the flag applies to `cmd`
  * (see [[Flags.applicable]]); commands apply their own defaults (e.g. dev port 8000). */
final case class Flags(
  cmd: CommandKind,
  root: String,
  port: Option[Int],
  api: Option[String],
  static: Option[String],
  out: Option[String],
  positional: List[String]
)

/** Shared GNU-style flag parser (spec FR-006; data-model.md §Flag).
  * Accepts `--flag=value` and `--flag value` for the standard flag set; rejects unknown
  * flags and flags that do not apply to the command (both → exit 2). */
object Flags:
  val Root   = FlagDef("--root",   FlagKind.Path)
  val Port   = FlagDef("--port",   FlagKind.Port)
  val Api    = FlagDef("--api",    FlagKind.Url)
  val Static = FlagDef("--static", FlagKind.Path)
  val Out    = FlagDef("--out",    FlagKind.Path)

  val all: List[FlagDef] = List(Root, Port, Api, Static, Out)
  private val byName: Map[String, FlagDef] = all.map(f => f.name -> f).toMap

  /** Flag applicability matrix (data-model.md §Flag; contracts/cli-command-schema.md). */
  def applicable(cmd: CommandKind): Set[String] = cmd match
    case CommandKind.Init => Set(Root.name)
    case CommandKind.Dev  => Set(Root.name, Port.name, Api.name, Static.name)
    case CommandKind.Dist => Set(Root.name, Out.name)
    case CommandKind.Test => Set(Root.name, Api.name, Static.name)

  def parse(args: Array[String]): Flags =
    if args.isEmpty then
      ExitCodes.die(ExitCodes.ArgError, "missing command (expected one of: init, dev, dist, test)")
    val first = args(0)
    if first == "--help" || first == "-h" || first == "help" then
      Console.println(HelpText)
      sys.exit(ExitCodes.Success)
    val cmd = CommandKind.from(first).getOrElse(
      ExitCodes.die(ExitCodes.ArgError, s"unknown command '$first' (expected: init, dev, dist, test; try --help)"))
    val allowed = applicable(cmd)
    val values = scala.collection.mutable.Map.empty[String, String]
    var positional = List.empty[String]
    var i = 1
    while i < args.length do
      val a = args(i)
      if a.startsWith("--") then
        val (flag, inlineOpt) =
          if a.indexOf('=') >= 0 then
            val eq = a.indexOf('='); (a.substring(0, eq), Some(a.substring(eq + 1)))
          else (a, None)
        val defn = byName.getOrElse(flag,
          ExitCodes.die(ExitCodes.ArgError, s"unknown flag '$flag'"))
        if !allowed.contains(flag) then
          ExitCodes.die(ExitCodes.ArgError, s"flag '$flag' does not apply to '$cmd'")
        val raw = inlineOpt match
          case Some(v) => v
          case None =>
            if i + 1 >= args.length then
              ExitCodes.die(ExitCodes.ArgError, s"flag '$flag' requires a value")
            i += 1; args(i)
        validate(defn, raw)
        values(flag) = raw
      else
        positional = positional :+ a
      i += 1
    build(cmd, values.toMap, positional)

  private def validate(defn: FlagDef, raw: String): Unit = defn.kind match
    case FlagKind.Port =>
      if raw.toIntOption.isEmpty then
        ExitCodes.die(ExitCodes.ArgError, s"--port must be an integer (got '$raw')")
    case FlagKind.Url =>
      if !(raw.startsWith("http://") || raw.startsWith("https://")) then
        ExitCodes.die(ExitCodes.ArgError, s"--api must be an http(s) URL (got '$raw')")
    case FlagKind.Path =>
      if raw.isEmpty then ExitCodes.die(ExitCodes.ArgError, "path flag value is empty")

  private def build(cmd: CommandKind, values: Map[String, String], positional: List[String]): Flags =
    Flags(
      cmd = cmd,
      root = values.getOrElse(Root.name, "."),
      port = values.get(Port.name).map(_.toInt),
      api = values.get(Api.name),
      static = values.get(Static.name),
      out = values.get(Out.name),
      positional = positional
    )

  val HelpText: String =
    """Usage: scalapage <command> [options]
      |
      |Commands:
      |  init   scaffold a new project in --root (default: .)
      |  dev    start the dev server with live reload
      |  dist   produce a static, self-hostable build in --out
      |  test   run YAML-described browser tests headlessly
      |
      |Common flags:
      |  --root <path>     project root (default: .)
      |  --port <n>        dev server port (default: 8000)           [dev]
      |  --api <url>       backend API base URL (http(s)://…)        [dev, test]
      |  --static <path>   path to static assets dir                [dev, test]
      |  --out <path>      output directory for the dist build       [dist]
      |
      |Run `scalapage <command> --help` for command-specific notes.""".stripMargin
