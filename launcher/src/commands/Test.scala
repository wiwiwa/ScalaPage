package scalapage.cli.commands

import scalapage.cli.{ExitCodes, Flags}
import scalapage.cli.testing.{Runner, TestParser, TestServe}
import java.io.File
import scala.io.Source
import scala.util.Using

/** `scalapage test` — run `*.test.yaml` in a JVM headless browser with deterministic pass/fail exit
  * codes for CI. The YAML DSL parser + Playwright runner are owned by feature 019 (Testing); this
  * command owns the flag surface + integer exit codes (feature 018). */
object Test:
  def run(flags: Flags): Int =
    val root = new File(flags.root).getCanonicalFile
    val files = discover(root, flags.positional)
    if files.isEmpty then
      Console.err.println(s"scalapage: no *.test.yaml found under ${root.getCanonicalPath}")
      return ExitCodes.GenericFailure

    val testFiles =
      try files.map { f => TestParser.parse(f.getCanonicalPath, read(f)) }
      catch case e: TestParser.ParseError =>
        Console.err.println(s"scalapage: ${e.getMessage}")
        return ExitCodes.GenericFailure

    Console.err.println(s"scalapage: compiling test page + serving under ${root.getName} ...")
    val (baseUri, stop) =
      try TestServe.start(root, flags.api, flags.static.map(s => new File(s)))
      catch case e: Exception =>
        Console.err.println(s"scalapage: ${e.getMessage}")
        return ExitCodes.GenericFailure

    try
      Console.err.println(s"scalapage: running ${testFiles.map(_.root.entries.length).sum} case group(s) in headless chromium ...")
      try Runner.run(baseUri, testFiles.toList)
      catch case e: Runner.BrowserBootstrap =>
        Console.err.println(s"scalapage: ${e.getMessage}")
        return ExitCodes.ToolchainFailure
    finally stop()

  /** Positional files if given; otherwise walk `--root` for `*.test.yaml`. */
  private def discover(root: File, positional: List[String]): Array[File] =
    if positional.nonEmpty then positional.map(s => new File(s).getCanonicalFile).toArray
    else
      Option(root.listFiles(f => f.isFile && f.getName.endsWith(".test.yaml")))
        .getOrElse(Array.empty[File]).sorted

  private def read(f: File): String =
    Using.resource(Source.fromFile(f))(_.mkString)
