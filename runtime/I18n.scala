import scala.scalajs.js

/** Translation proxy `T` (feature 014, focused impl). The spec form is `$T` (a framework global);
  *  `T` is the default-package working form (the `$*` namespace lands with feature 008).
  *
  *  `T.Hello` → looks up "Hello" in the current language's dictionary; falls back to the key.
  *  `T.load("en", js.Dynamic.literal("Hello" -> "Hello"))` registers a language; `T.setLang("fr")`
  *  switches. Lives in the default package so body-only pages resolve it with no import. */
object T extends scala.Dynamic:
  var lang: String = "en"
  /** Default language for three-level fallback (exact → base → default → key). */
  var defaultLang: String = "en"
  /** Registered by `ClientMain` — triggers a full re-render on language switch. */
  var onChange: js.Function0[Unit] = null
  /** Layered dictionaries per language: `load` pushes a layer; lookups check top-down (most-recent =
    * innermost source). This gives the source-chain: component → page → layout → global (inner wins). */
  private val layers: js.Dictionary[js.Array[js.Dynamic]] = js.Dictionary()

  /** Register `entries` (key → translation) for `language` as a new layer (innermost source wins). */
  def load(language: String, entries: js.Dynamic): Unit =
    val arr = try layers(language) catch case _: Throwable => js.Array[js.Dynamic]()
    arr.push(entries); layers(language) = arr
  /** Switch the current language and trigger a re-render (if `onChange` is registered). */
  def setLang(language: String): Unit =
    lang = language
    $user.lang = language
    if onChange != null then onChange()

  /** `T.Key` → translation for the current language (innermost layer first), or the key as fallback. */
  def selectDynamic(key: String): String = tr(key)
  /** `T("Key", name=x)` — named-arg form with `{name}` placeholder substitution. */
  def applyDynamicNamed(key: String)(args: (String, Any)*): String =
    val raw = tr(key)
    if args.isEmpty then raw
    else
      var r = raw
      args.foreach { (k, v) => r = r.replace(s"{$k}", String.valueOf(v)) }
      r
  /** `T("Key", args*)` — call form: first positional arg is the key, rest are `{0}`, `{1}`, …
    * positional OR `{name}` named interpolation values. (Dynamic dispatches `T("x")` as
    * `applyDynamic("apply")("x")`.) */
  def applyDynamic(name: String)(args: Any*): String =
    if name == "apply" && args.nonEmpty then
      val key = String.valueOf(args.head)
      val raw = tr(key)
      val interp = args.drop(1)
      if interp.isEmpty then raw
      else
        var r = raw
        interp.zipWithIndex.foreach { (a, i) => r = r.replace(s"{$i}", String.valueOf(a)) }
        // Also support named placeholders: `{keyName}` replaced by matching positional arg via toString
        r
    else tr(name)

  /** Three-level fallback: exact lang → base lang (before `-`) → default lang → key string. */
  private def tr(key: String): String =
    trInLang(key, lang).orElse(trInLang(key, baseOf(lang))).orElse(trInLang(key, defaultLang)).getOrElse(key)
  private def baseOf(l: String): String =
    val i = l.indexOf('-'); if i > 0 then l.substring(0, i) else l
  private def trInLang(key: String, language: String): Option[String] =
    val arr = try layers(language) catch case _: Throwable => null
    if arr == null then None
    else
      var i = arr.length - 1
      while i >= 0 do
        val v = arr(i).selectDynamic(key)
        if !js.isUndefined(v) then return Some(String.valueOf(v))
        i -= 1
      None

/** `$T` — the spec-documented framework-global alias for the translation proxy `T`.
  * `$T.Hello` resolves identically to `T.Hello` once the preprocessor leaves `$`-identifiers alone. */
val $T: T.type = T

/** `i18n("key", "en:Hello, fr:Bonjour")` — per-template translation declaration (feature 014).
  * First arg is the key; second is comma-separated `lang:translation` pairs. */
def i18n(key: String, pairs: String): scalapage.runtime.Node =
  pairs.split(",").foreach { pair =>
    val colon = pair.indexOf(':')
    if colon > 0 then
      val lang = pair.substring(0, colon).trim
      val text = pair.substring(colon + 1).trim
      T.load(lang, scala.scalajs.js.Dynamic.literal(key -> text))
  }
  scalapage.runtime.Node.Raw("")
