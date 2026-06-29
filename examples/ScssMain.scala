import scalapage.runtime.*

/** M8 scss/sass preprocessor — expands nesting, then scopes. Minimal stack-based
  *  compiler: `{` pushes a selector, `;`/`}` emit a (parent-prefixed) declaration rule. */
object ScssMain:
  /** Expand SCSS nesting to flat CSS rules: List[(selector, declarations)]. */
  def compileScss(scss: String): List[(String, String)] =
    val s = scss.replaceAll("\\s+", " ").trim
    val out = scala.collection.mutable.ListBuffer[(String, String)]()
    val selStack = scala.collection.mutable.Stack[String]()
    val buf = new StringBuilder
    def emitDecl(): Unit =
      val d = buf.toString.trim
      if d.nonEmpty then out += (selStack.reverse.mkString(" ") -> d)
      buf.clear()
    var i = 0
    while i < s.length do
      s(i) match
        case '{' => selStack.push(buf.toString.trim); buf.clear()
        case ';' => emitDecl()
        case '}' => emitDecl(); if selStack.nonEmpty then selStack.pop()
        case c   => buf += c
      i += 1
    out.toList

  def scopeCss(rules: List[(String, String)], scope: String): String =
    val p = s"""[data-scope="$scope"]"""
    rules.map { (sel, decl) => s"$p $sel { $decl }" }.mkString("\n")

  def main(args: Array[String]): Unit =
    val scss = ".card { background: blue; .title { font-weight: bold; color: red } border: 1px }"
    println("-- input scss --"); println(scss)
    println("-- compiled (nested -> flat) + scoped [data-scope=tA] --")
    println(scopeCss(compileScss(scss), "tA"))
