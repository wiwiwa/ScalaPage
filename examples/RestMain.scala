import scalapage.runtime.*

/** M7 — `$rest`/SSE/forms mechanisms:
  *  - REST fetch -> shallow-merge into host scope (skip `$*`)
  *  - reconnect policy: 5xx/429/network -> Retry; other 4xx -> Stop; 401 -> Logout
  *  - forms reject SSE (`text/event-stream`) with status 415 */
object RestMain:
  def main(args: Array[String]): Unit =

    // (1) REST merge into scope, skipping $-prefixed keys (security: $-reservation)
    val scope = new Scope()
    val payload: Map[String, Any] = Map("name" -> "Ada", "age" -> 30, "$user" -> "evil")  // $user must be skipped
    payload.foreach { (k, v) => if !k.startsWith("$") then scope.write(k, v) }
    val name = scope("name"); val age = scope("age"); val dollarUserSkipped = scope("$user") != "evil"
    println(s"rest merge: name=$name age=$age dollar-user-skipped=$dollarUserSkipped")

    // (2) reconnect policy
    def policy(status: Int): String =
      if status == 401 then "LOGOUT"
      else if status == 429 || status >= 500 then "RETRY"
      else if status >= 400 then "STOP"
      else "RETRY" // network / other
    for s <- Seq(200, 401, 403, 404, 429, 500, 503) do println(f"  status=$s%-3d -> ${policy(s)}")

    // (3) forms reject SSE
    def formStatus(contentType: String): Int = if contentType.trim.startsWith("text/event-stream") then 415 else 200
    println(s"form + SSE -> status=${formStatus("text/event-stream")}")
    println(s"form + JSON -> status=${formStatus("application/json")}")
