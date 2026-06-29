package scalapage.toolchain

import scala.io.Source
import java.io.PrintWriter
import org.snakeyaml.engine.v2.api.{Load, LoadSettings}
import scala.jdk.CollectionConverters.*

/** Body-only → tokenize (string-aware) → rewrite + brace-wrap.
  *  Rewrites lowercase tag calls, leaf tags, and bare scope reads/writes to `this.`.
  *  Leaves PascalCase (components), named-arg names, keywords, and bound names alone. */
object Preprocess:
  private val keywords = Set(
    "if","for","while","do","val","var","def","class","object","trait","enum","given",
    "new","throw","try","catch","finally","return","match","case","yield","then","else",
    "println","print","printf","this","super","true","false","null",
    "import","package","extends","with","type","opaque","transparent","inline","open","abstract","final","sealed","override","using","implicit",
    "Some","None","Nil","List","Map","Set","Array","Vector","Seq","Option","Tuple","scope",
    "js","scala","scalajs","scalapage","java","org","com",
    "i18n"
  )
  private val bindingKws = Set("val","var","def","for","case")

  /** Parse `i18n"""…"""` YAML content (lang → key → translation) and emit `T.load(...)` calls. */
  private def i18nToLoadCalls(yaml: String): String =
    try
      val parsed = new Load(LoadSettings.builder().build())
        .loadFromString(yaml).asInstanceOf[java.util.Map[String, java.util.Map[String, Any]]]
      val sb = new StringBuilder
      for (lang, entries) <- parsed.asScala do
        val pairs = entries.asScala.map { (k, v) =>
          s""""${escQ(k)}" -> "${escQ(String.valueOf(v))}" """
        }.mkString(", ")
        sb ++= s"""T.load("$lang", js.Dynamic.literal($pairs))""" + "\n"
      sb.toString
    catch case _: Throwable => ""

  private def extractLambdaParams(body: String, start: Int): Set[String] =
    var depth = 1
    var i = start + 1
    val params = scala.collection.mutable.Set[String]()
    var inType = false
    while i < body.length && depth > 0 do
      val c = body(i)
      if c == '(' then
        depth += 1
        i += 1
      else if c == ')' then
        depth -= 1
        i += 1
      else if c == ':' then
        inType = true
        i += 1
      else if c == ',' then
        inType = false
        i += 1
      else if c.isLetter || c == '_' then
        var j = i
        while j < body.length && (body(j).isLetterOrDigit || body(j) == '_') do j += 1
        val name = body.substring(i, j)
        if !inType && !keywords.contains(name) then
          params += name
        i = j
      else
        i += 1
    
    var k = i
    while k < body.length && (body(k) == ' ' || body(k) == '\t' || body(k) == '\n' || body(k) == '\r') do k += 1
    if k + 1 < body.length && body(k) == '=' && body(k+1) == '>' then
      params.toSet
    else
      Set.empty

  /** Last non-whitespace char appended to `sb` (skips spaces/tabs/newlines), so a named argument
    * reached after `, ` / `,\n` (and a selector after `.`) is still recognized by its separator
    * rather than by the immediately preceding space/newline. */
  private def escQ(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

  private def lastMeaningfulChar(sb: StringBuilder): Char =
    var i = sb.length - 1
    while i >= 0 && (sb(i) == ' ' || sb(i) == '\t' || sb(i) == '\n' || sb(i) == '\r') do i -= 1
    if i >= 0 then sb(i) else '\n'


  def prefixFor(name: String, peek: Char, peek2: Char, atLineStart: Boolean, isNamedArg: Boolean, bound: Set[String]): String =
    if keywords.contains(name) then ""
    else if name.head.isUpper then ""
    else if bound.contains(name) then ""
    else if peek == '(' then "this."
    else if atLineStart && peek == ':' then "this."
    else if atLineStart && (peek == '\n' || peek == '\r') then "this."
    else if peek == '=' && peek2 != '=' then { if isNamedArg then "" else "this." }
    else "this."

  def rewrite(body: String): String =
    val sb = new StringBuilder
    val bound = scala.collection.mutable.Set[String]()
    var i = 0; var ls = true
    while i < body.length do
      val c = body(i)
      if c == '"' && i + 2 < body.length && body(i + 1) == '"' && body(i + 2) == '"' then
        // Triple-quoted string """...""" — copy verbatim (handles i18n"""...""" content too, but
        // i18n triple-quote is intercepted earlier in the identifier handler)
        sb.append("\"\"\""); i += 3
        while i < body.length do
          if i + 2 < body.length && body(i) == '"' && body(i + 1) == '"' && body(i + 2) == '"' then
            sb.append("\"\"\""); i += 3; i = body.length // done
          else { sb += body(i); i += 1 }
      else if c == '"' || c == '\'' then
        val q = c; sb += c; i += 1
        while i < body.length && body(i) != q do
          if body(i) == '\\' && i + 1 < body.length then { sb += body(i); sb += body(i + 1); i += 2 }
          else { sb += body(i); i += 1 }
        if i < body.length then { sb += body(i); i += 1 }
      else if c == '\n' then { sb += c; i += 1; ls = true }
      else if c == '(' then
        val lps = extractLambdaParams(body, i)
        if lps.nonEmpty then bound ++= lps
        sb += c; i += 1; ls = false
      else if c == ')' then { sb += c; i += 1; ls = false }
      else if c == '$' && i + 1 < body.length && (body(i + 1).isLetter || body(i + 1) == '_') then
        // Framework global ($-prefixed): output `$identifier` verbatim — no `this.` prefix.
        sb += '$'
        var j = i + 1; while j < body.length && (body(j).isLetterOrDigit || body(j) == '_') do j += 1
        sb ++= body.substring(i + 1, j)
        i = j; ls = false
      else if c.isLetter || c == '_' then
        var j = i; while j < body.length && (body(j).isLetterOrDigit || body(j) == '_') do j += 1
        val name = body.substring(i, j)
        
        // Single parameter lambda check:
        var lookAhead = j
        while lookAhead < body.length && (body(lookAhead) == ' ' || body(lookAhead) == '\t' || body(lookAhead) == '\n' || body(lookAhead) == '\r') do lookAhead += 1
        if lookAhead + 1 < body.length && body(lookAhead) == '=' && body(lookAhead+1) == '>' then
          bound += name

        var k = j; while k < body.length && (body(k) == ' ' || body(k) == '\t') do k += 1
        val peek  = if k < body.length then body(k) else '\n'
        val peek2 = if k + 1 < body.length then body(k + 1) else '\n'
        val prevOut = lastMeaningfulChar(sb)
        val isNamedArg = (prevOut == '(' || prevOut == ',')
        val pfx = if prevOut == '.' then "" else prefixFor(name, peek, peek2, ls, isNamedArg, bound.toSet)

        // Special: i18n"""...""" → parse YAML, emit T.load calls (feature 014 per-template interpolator)
        var i18nHandled = false
        if name == "i18n" && j + 2 < body.length && body(j) == '"' && body(j + 1) == '"' && body(j + 2) == '"' then
          val contentStart = j + 3
          val closeIdx = body.indexOf("\"\"\"", contentStart)
          if closeIdx >= 0 then
            sb ++= i18nToLoadCalls(body.substring(contentStart, closeIdx))
            i = closeIdx + 3; ls = false; i18nHandled = true

        if !i18nHandled then
          sb ++= pfx; sb ++= name
          if pfx == "this." && ls && (peek == '\n' || peek == '\r') then sb ++= "()"  // leaf tag → applyDynamic
          if bindingKws.contains(name) then
            var m = j; while m < body.length && !body(m).isLetter && body(m) != '_' do m += 1
            var n = m; while n < body.length && (body(n).isLetterOrDigit || body(n) == '_') do n += 1
            if n > m then bound += body.substring(m, n)
          i = j; ls = false
      else { sb += c; i += 1; ls = false }
    sb.toString

  def main(args: Array[String]): Unit =
    if args.length < 3 then sys.error("usage: Preprocess <in> <out> <objName> [base]")
    val in = args(0); val out = args(1); val objName = args(2)
    val base = if args.length > 3 then args(3) else "scalapage.runtime.Page"
    val src = scala.io.Source.fromFile(in)(scala.io.Codec.UTF8)
    val body =
      try src.mkString finally src.close()
    val rewritten = rewrite(body)
    val prologue =
      "import scala.scalajs.js\n" +
      s"object $objName extends $base { def render: scalapage.runtime.Node = scalapage.runtime.template {"
    val bodyPart = if rewritten.endsWith("\n") then rewritten else rewritten + "\n"
    val content = prologue + "\n" + bodyPart + "} }\n"
    val fos = new java.io.FileOutputStream(out)
    try fos.write(content.getBytes("UTF-8")) finally fos.close()
    Console.println(s"preprocessed $in -> $out")
