import scala.language.dynamics

/** M8 i18n — `$T` translation proxy (scala.Dynamic). Look up by dot (`$T.Hello`),
  *  backtick, or call (`$T("Hello {name}")`). Source-major resolution (decision A):
  *  component -> page -> layout -> global, tiers exact -> base -> default -> key. */
object `$T` extends Dynamic:
  private var lang = "en"
  private val defaultLang = "en"
  // sources: innermost (component) first
  private val sources: List[Map[String, Map[String, String]]] = List(
    Map("Hello" -> Map("en" -> "Hi-comp")),
    Map("Hello" -> Map("fr" -> "Bonjour-global", "en" -> "Hi-global"))
  )
  def setLang(l: String): Unit = lang = l
  def selectDynamic(key: String): String = resolve(key)   // $T.Hello
  def applyDynamic(key: String)(args: Any*): String =      // $T("Hello {name}")
    resolve(key)
  private def base(l: String): String = l.takeWhile(_ != '_')
  private def resolve(key: String): String =
    var out = key
    var found = false
    for src <- sources if !found do
      for tier <- List(lang, base(lang), defaultLang) if !found do
        src.get(key).flatMap(_.get(tier)) match
          case Some(v) => out = v; found = true
          case None    => ()
    out

object I18nMain:
  def main(args: Array[String]): Unit =
    `$T`.setLang("fr")
    val dot = `$T`.Hello
    println(s"dot     (lang=fr, source-major) = $dot  (expect Hi-comp)")
    `$T`.setLang("en")
    val call = `$T`.applyDynamic("Hello")()
    println(s"call    (lang=en)               = $call  (expect Hi-comp)")
    val miss = `$T`.Missing
    println(s"missing (terminal fallback)     = $miss  (expect Missing)")
