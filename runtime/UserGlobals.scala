import scala.scalajs.js

/** `$user` — framework global for user/auth state (feature 008 surface).
  * `$user.lang` (current language, synced with `T`), `$user.roles` (a `js.Array[String]`),
  * `$user.lang_default` (default language for i18n fallback), `$user.name` (display name).
  * `$user.logout()` clears roles + name. `$user.setAuthHeader(fn)` stores a fetch header injector.
  * Guard attributes (`$role`, `$lang`) check these for conditional rendering. */
object $user:
  var lang: String = "en"
  var lang_default: String = "en"
  var name: String = ""
  var roles: js.Array[String] = js.Array()
  var loginUrl: String = ""
  private var authHeaderFn: js.Function0[String] = null
  def setAuthHeader(fn: js.Function0[String]): Unit = authHeaderFn = fn
  def authHeader: String = if authHeaderFn != null then authHeaderFn() else ""
  def logout(): Unit = { roles = js.Array(); name = ""; authHeaderFn = null }
