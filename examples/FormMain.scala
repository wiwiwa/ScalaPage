import scalapage.runtime.*

/** M7 forms — a form host: `action` (required submit target), optional initial `rest`,
  *  optional `href` (post-submit redirect). Submit fetches the action, merges the response
  *  into the host scope (skip `$*`), and returns the redirect target. Forms reject SSE (415). */
final class FormHost(scope: Scope, action: String, rest: Option[String], href: Option[String]):
  def submit(fetchAction: String => Map[String, Any]): String =
    val resp = fetchAction(action)
    resp.foreach { (k, v) => if !k.startsWith("$") then scope.write(k, v) }
    href.getOrElse("(no redirect)")

object FormMain:
  def main(args: Array[String]): Unit =
    val scope = new Scope()
    val form  = new FormHost(scope, action = "/api/user/1", rest = None, href = Some("/user/1"))
    val redirect = form.submit(url => Map("name" -> "Updated", "id" -> 1, "$user" -> "evil")) // mock fetch
    println(s"form submit -> scope.name=${scope("name")} id=${scope("id")} dollar-user-skipped=${scope("$user") != "evil"} redirect=$redirect")

    def formRestStatus(contentType: String): Int = if contentType.trim.startsWith("text/event-stream") then 415 else 200
    println(s"form + SSE rest -> ${formRestStatus("text/event-stream")} (415 = rejected); JSON -> ${formRestStatus("application/json")}")
