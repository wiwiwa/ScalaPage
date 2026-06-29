import scalapage.runtime.*

/** M8 scoped CSS — each template's CSS is isolated by a stable per-template data-scope:
  *  selectors get a [data-scope="..."] prefix so they only match that template. */
object CssMain:
  // Naive scoping: prefix each top-level selector (comma-separated before '{') with the scope.
  def scopeCss(css: String, scope: String): String =
    val prefix = s"""[data-scope="$scope"]"""
    css.split("\\}").map(_.trim).filter(_.nonEmpty).map(_ + "}").map { rule =>
      val brace = rule.indexOf('{')
      if brace < 0 then rule
      else
        val sels = rule.substring(0, brace).split(",").map(_.trim).filter(_.nonEmpty)
        val body = rule.substring(brace)
        sels.map(s => s"$prefix $s").mkString(", ") + body
    }.mkString("\n")

  def main(args: Array[String]): Unit =
    // two templates use the SAME class name with DIFFERENT styles — scoping isolates them
    val cardA = ".card { background: blue } .card .title { font-weight: bold }"
    val cardB = ".card { background: red }"
    println("-- template A (scope=tA) --")
    println(scopeCss(cardA, "tA"))
    println("-- template B (scope=tB) --")
    println(scopeCss(cardB, "tB"))
    println("-- isolation: same .card class, different scope prefix -> no collision --")
