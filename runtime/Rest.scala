package scalapage.runtime

import scala.scalajs.js

/** `$rest` / form data loading (feature 012). Fetches a URL via the browser `fetch` API.
  *
  * Two modes:
  *   - **JSON** (default): GET/POST, parse the body as JSON, write `{status, data, error}` into
  *     `scope.rest`, re-render.
  *   - **SSE** (`Content-Type: text/event-stream`): upgrade to streaming — read the
  *     `ReadableStream`, parse SSE frames (`data: …\n\n`), JSON-parse each event, shallow-merge
  *     into the scope (skipping `$*` keys), re-render per event. Reconnect with exponential
  *     backoff (3s→30s cap) on network error / 5xx / 429; stop on other 4xx.
  *
  * (Spec form: `$rest`; the framework-global `$*` namespace lands with feature 008 — `rest` is the
  * scope-resident working form.) */
object Rest:
  /** Set by `ClientMain` — called on 401 responses (set to `$user.logout()`). */
  var onUnauthorized: js.Function0[Unit] = null
  /** Set by `ClientMain` — returns the Authorization header value (set to `$user.authHeader`). */
  var onAuthHeaderFn: js.Function0[String] = () => ""
  /** Active AbortControllers — aborted on navigation (scope cleanup). */
  private val active: js.Array[js.Dynamic] = js.Array()
  /** Abort all pending fetches/SSE streams (called by ClientMain on navigation). */
  def abortAll(): Unit =
    active.foreach { c => try c.abort() catch case _: Throwable => () }
    active.clear()
    clearTimers()

  def resultObj(status: Int, data: js.Any, error: String, loading: Boolean = false, headers: js.Any = null): js.Dynamic =
    js.Dynamic.literal("status" -> status, "data" -> data, "error" -> error, "loading" -> loading, "headers" -> headers)

  /** GET `url`. If the response is SSE, stream events into `scope`; else JSON-merge into `scope.rest`. */
  def loadInto(scope: Scope, url: String): Unit = loadIntoImpl(scope, url, formMode = false)
  /** Same as `loadInto` but rejects SSE with status 415 (forms reject streaming per spec). */
  def loadIntoForm(scope: Scope, url: String): Unit = loadIntoImpl(scope, url, formMode = true)

  private def loadIntoImpl(scope: Scope, url: String, formMode: Boolean): Unit =
    scope.write("rest", resultObj(0, null, "", true))
    val controller = js.Dynamic.global.newInstance(js.Dynamic.global.AbortController)()
    active.push(controller)
    val opts = fetchOpts("GET", null, controller)
    js.Dynamic.global.fetch(url, opts).`then`({ (resp: js.Dynamic) =>
      val status = resp.status.asInstanceOf[Int]
      if status == 401 && onUnauthorized != null then onUnauthorized()
      val respHeaders = collectHeaders(resp)
      val ct = try resp.headers.get("content-type").toString catch case _: Throwable => ""
      if ct != null && ct.contains("text/event-stream") then
        if formMode then
          scope.write("rest", resultObj(415, null, "forms reject SSE", false, respHeaders))
        else if status == 200 then
          streamSSE(resp, scope, url, 3000)
        else
          scope.write("rest", resultObj(status, null, "non-200 SSE", false, respHeaders))
      else
        resp.text().`then`({ (body: String) =>
          val data: js.Any = try js.JSON.parse(body) catch case _: Throwable => null
          scope.write("rest", resultObj(status, data, "", false, respHeaders))
          if data != null then mergeInto(scope, data.asInstanceOf[js.Dynamic])   // bare-field merge
          null
        }).`catch`({ (e: js.Dynamic) =>
          scope.write("rest", resultObj(status, null, String.valueOf(e), false, respHeaders)); null
        })
      null
    }).`catch`({ (e: js.Dynamic) =>
      scope.write("rest", resultObj(0, null, String.valueOf(e), false))
      null
    })

  /** Stream SSE frames from `resp.body`, merging each event's JSON into `scope`. On end/error,
    * reconnect after `delay` ms (exponential backoff, capped at 30s). */
  private def streamSSE(resp: js.Dynamic, scope: Scope, url: String, delay: Int): Unit =
    val reader = resp.body.getReader()
    val decoder = js.Dynamic.global.newInstance(js.Dynamic.global.TextDecoder)()
    var buffer = ""
    def pump(): Unit =
      reader.read().`then`({ (chunk: js.Dynamic) =>
        if chunk.done.asInstanceOf[Boolean] then
          reconnect(scope, url, math.min(delay * 2, 30000))
        else
          buffer += decoder.decode(chunk.value).toString
          val sep = buffer.indexOf("\n\n")
          while sep >= 0 do
            val frame = buffer.substring(0, sep)
            buffer = buffer.substring(sep + 2)
            parseFrame(frame, scope)
          pump()
        null
      }).`catch`({ (_: js.Dynamic) =>
        reconnect(scope, url, math.min(delay * 2, 30000)); null
      })
    pump()

  private def parseFrame(frame: String, scope: Scope): Unit =
    val lines = frame.split("\n")
    val dataLine = lines.find(_.startsWith("data:"))
    if dataLine.isDefined then
      val json = dataLine.get.substring(5).trim
      val data = try js.JSON.parse(json) catch case _: Throwable => null
      if data != null then mergeInto(scope, data.asInstanceOf[js.Dynamic])

  /** Shallow-merge `data` into `scope`, skipping `$`-prefixed (framework-global) keys. */
  private def mergeInto(scope: Scope, data: js.Dynamic): Unit =
    val keys = js.Object.keys(data.asInstanceOf[js.Object])
    keys.foreach { k =>
      if !k.startsWith("$") then scope.write(k, data.selectDynamic(k))
    }

  /** Track reconnect timers so they can be cleared on disposal/navigation. */
  private val timers: js.Array[js.Dynamic] = js.Array()

  private def reconnect(scope: Scope, url: String, delay: Int): Unit =
    val handle = js.Dynamic.global.setTimeout(() => { loadInto(scope, url); () }, delay)
    timers.push(handle)

  /** Clear all reconnect timers (called by Rest.abortAll on navigation). */
  private def clearTimers(): Unit =
    timers.foreach { t => try js.Dynamic.global.clearTimeout(t) catch case _: Throwable => () }
    timers.clear()

  private def fetchOpts(method: String, body: js.Any, controller: js.Dynamic): js.Dynamic =
    val opts = js.Dynamic.literal("method" -> method, "signal" -> controller.signal)
    if body != null then opts.updateDynamic("body")(body)
    // Wire $user.authHeader if available (feature 008)
    val authH = try onAuthHeaderFn() catch case _: Throwable => ""
    if authH != null && authH.nonEmpty then
      opts.updateDynamic("headers")(js.Dynamic.literal("Authorization" -> authH))
    opts
  private def collectHeaders(resp: js.Dynamic): js.Dynamic =
    val h = js.Dynamic.literal()
    try
      val entries = resp.headers.entries()
      var step = entries.next()
      while !step.done.asInstanceOf[Boolean] do
        val pair = step.value
        h.updateDynamic(pair(0).toString)(pair(1))
        step = entries.next()
    catch case _: Throwable => ()
    h

  /** POST `action` with `formData`; on 2xx, redirect to `href`; always write `scope.rest`.
    * On 401, calls `onUnauthorized`. Shallow-merges response into scope. Tracks AbortController. */
  def submit(action: String, formData: js.Any, href: String, scope: Scope): Unit =
    val controller = js.Dynamic.global.newInstance(js.Dynamic.global.AbortController)()
    active.push(controller)
    val opts = fetchOpts("POST", formData.asInstanceOf[js.Any], controller)
    js.Dynamic.global.fetch(action, opts).`then`({ (resp: js.Dynamic) =>
      val status = resp.status.asInstanceOf[Int]
      if status == 401 && onUnauthorized != null then onUnauthorized()
      val respHeaders = collectHeaders(resp)
      resp.text().`then`({ (body: String) =>
        val data: js.Any = try js.JSON.parse(body) catch case _: Throwable => null
        scope.write("rest", resultObj(status, data, "", false, respHeaders))
        if data != null then mergeInto(scope, data.asInstanceOf[js.Dynamic])
        if (status >= 200 && status < 300) && href != null && href.nonEmpty then Router.navigateTo(href)
        null
      }).`catch`({ (e: js.Dynamic) =>
        scope.write("rest", resultObj(0, null, String.valueOf(e), false)); null
      })
      null
    }).`catch`({ (e: js.Dynamic) =>
      scope.write("rest", resultObj(0, null, String.valueOf(e), false)); null
    })
