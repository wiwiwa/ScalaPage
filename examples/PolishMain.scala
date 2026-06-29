import scala.util.boundary, boundary.break

/** M8 polish — titles, i18n (source-major), security. Pure-mechanism validation. */
object PolishMain:
  def main(args: Array[String]): Unit =

    // Titles: child->root chain folded into document.title
    val chain = List("Page", "Section", "App")  // child -> root
    println(s"document.title = ${chain.mkString(" - ")}")

    // i18n — source-major resolution (decision A): inner source's ANY tier beats outer's exact tier
    // sources: component -> page -> layout -> global ; each: lang -> key -> text
    val component = Map("en" -> Map("hello" -> "Hi-comp"))
    val global    = Map("fr" -> Map("hello" -> "Bonjour-global"), "en" -> Map("hello" -> "Hi-global"))
    val sources   = List(component, global)            // component first (innermost)
    def base(l: String): String = l.takeWhile(_ != '_')
    def resolve(key: String, lang: String, defaultLang: String): String = boundary:
      for src <- sources do
        for tier <- List(lang, base(lang), defaultLang) do
          src.get(tier).flatMap(_.get(key)) match
            case Some(v) => break(v)
            case None    => ()
      key                                                     // terminal fallback
    // lang=fr, default=en: source-major picks component's EN over global's FR
    println(s"i18n hello (fr, source-major) = ${resolve("hello", "fr", "en")}  (expect Hi-comp)")
    println(s"i18n missing key              = ${resolve("nope", "fr", "en")}  (expect nope)")

    // Security — string children escaped; raw opt-out verbatim
    def escape(s: String): String = s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
    println(s"escape  : ${escape("<b>x</b> & y")}")
    println(s"raw     : ${"<b>trusted</b>"}  (verbatim)")

    // Guard attributes — $role (OR over user.roles), $lang (== user.lang)
    val userRoles = Set("editor"); val userLang = "fr"
    def roleGuard(roles: String): Boolean = roles.split("[ ,]").exists(userRoles.contains)
    def langGuard(lang: String): Boolean = userLang == lang
    println(s"guard role='admin editor' user=[editor] -> ${roleGuard("admin editor")}")  // true
    println(s"guard role='admin'       user=[editor] -> ${roleGuard("admin")}")           // false
    println(s"guard lang=fr user=fr -> ${langGuard("fr")} / lang=en -> ${langGuard("en")}")
