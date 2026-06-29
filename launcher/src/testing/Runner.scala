package scalapage.cli.testing

import com.microsoft.playwright.*
import com.microsoft.playwright.options.WaitForSelectorState
import java.nio.file.Paths

/** Executes parsed [[TestFile]]s in a JVM-driven headless browser (Playwright for Java — research R2).
  *
  * The browser is driven exclusively through DOM/web APIs (FR-003): no Scala.js / runtime coupling.
  * Cases run in flattened source order; an omitted `goto` continues from the current page (FR-007).
  * Returns `0` iff every case passed, `1` if any case failed; throws [[BrowserBootstrap]] on
  * browser-launch failure (the `test` command maps that to exit `3`). */
object Runner:
  /** Default per-case assertion timeout (research R7). */
  val DefaultTimeout: Int = 5000

  /** Raised when the headless browser cannot be launched; the caller maps it to exit `3`. */
  final class BrowserBootstrap(msg: String) extends RuntimeException(msg)

  /** Run the parsed test files against the served `baseUri`. Returns 0 iff every case passed. */
  def run(baseUri: String, testFiles: List[TestFile]): Int =
    // We supply our own chromium via SCALAPAGE_BROWSER_PATH — skip Playwright's bundled-browser
    // validation (library deps audit) so it doesn't print a misleading "install browsers" box.
    val createOpts = new Playwright.CreateOptions()
      .setEnv(java.util.Map.of(
        "PLAYWRIGHT_SKIP_VALIDATE_HOST_REQUIREMENTS", "1",
        "PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1"))
    val pw = Playwright.create(createOpts)
    val browser =
      try launch(pw)
      catch
        case e: Throwable => pw.close(); throw BrowserBootstrap(s"chromium launch failed: ${e.getMessage}")
    try
      val context = browser.newContext()
      val page = context.newPage() // shared across cases — an omitted `goto` continues from current page (FR-007)
      var anyFail = false
      for tf <- testFiles; (fullName, tc) <- flatten(tf.root) do
        val res = runCase(page, baseUri, fullName, tc)
        val tag = if res.passed then "PASS" else "FAIL"
        Console.out.println(s"  $tag  $fullName" + (if res.message.nonEmpty then s" — ${res.message}" else ""))
        if !res.passed then anyFail = true
      if anyFail then 1 else 0
    finally { browser.close(); pw.close() }

  private def launch(pw: Playwright): Browser =
    val o = new BrowserType.LaunchOptions().setHeadless(true)
    sys.env.get("SCALAPAGE_BROWSER_PATH").foreach(p => o.setExecutablePath(Paths.get(p)))
    pw.chromium().launch(o)

  // ── flatten (FR-004) ──────────────────────────────────────────────────────────────────────
  /** Walk the root group recursively, emitting `(fullName, TestCase)` in flattened source order.
    * The root's own name (file stem) is NOT prepended — naming starts at the root's children. */
  private def flatten(root: Group): List[(String, TestCase)] =
    root.entries.flatMap(walk(_, Nil))
  private def walk(entry: GroupEntry, ancestors: List[String]): List[(String, TestCase)] = entry match
    case GroupEntry.LeafCase(c)    => List((c.fullName(ancestors), c))
    case GroupEntry.NestedGroup(g) => g.entries.flatMap(walk(_, ancestors :+ g.name))

  // ── per-case execution ────────────────────────────────────────────────────────────────────
  private final case class CaseResult(passed: Boolean, message: String)
  private final class State(var lastStatus: Option[Int] = None)

  private def runCase(page: Page, baseUri: String, fullName: String, tc: TestCase): CaseResult =
    val timeout = tc.timeout.getOrElse(DefaultTimeout).toLong
    page.setDefaultTimeout(timeout)
    val state = new State()
    try
      var failure: Option[String] = None
      var i = 0
      while i < tc.actions.length && failure.isEmpty do
        failure = execute(page, baseUri, tc.actions(i), timeout, state)
        i += 1
      CaseResult(failure.isEmpty, failure.getOrElse(""))
    catch case e: PlaywrightException => CaseResult(false, s"unexpected error: ${concise(e)}")

  private def execute(page: Page, baseUri: String, a: Action, timeout: Long, st: State): Option[String] =
    try a match
        case Action.Goto(p) =>
          val resp = page.navigate(resolveUrl(baseUri, p))
          if resp != null then st.lastStatus = Some(resp.status())
          None
        case Action.Fill(items)    => items.foreach { (s, v) => page.fill(s, v) }; None
        case Action.Select(items)  => items.foreach { (s, v) => page.selectOption(s, Array(v)) }; None
        case Action.Click(sel)     => page.click(sel); None
        case Action.Url(expected)  => if page.url() == expected then None else Some(s"url expected '$expected' but was '${page.url()}'")
        case Action.Status(code)   => st.lastStatus match
          case Some(s) if s == code => None
          case Some(s)              => Some(s"status expected $code but was $s")
          case None                 => Some("status assertion needs a preceding goto (no navigation response captured)")
        case Action.Js(expr)       => if isTruthy(page.evaluate("(() => (" + expr + "))()")) then None else Some(s"js expression was falsy: $expr")
        case Action.Has(t)         => assertPresent(page, t, timeout)
        case Action.Wait(t)        => assertPresent(page, t, timeout)
        case Action.No(t)          => if present(page, t) then Some("expected target absent but it is present") else None
        case Action.Timeout(_)     => None // lifted into TestCase.timeout by the parser; no-op here
    catch case e: PlaywrightException => Some(s"${a.productPrefix.toLowerCase} failed: ${concise(e)}")

  // ── selector-target evaluation ────────────────────────────────────────────────────────────
  /** For `has` / `wait`: every item must be present within `timeout`. */
  private def assertPresent(page: Page, t: SelectorTarget, timeout: Long): Option[String] = t match
    case SelectorTarget.Css(sel) =>
      page.waitForSelector(sel, new Page.WaitForSelectorOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(timeout))
      None
    case SelectorTarget.TextObject(items) =>
      items.collectFirst { case (sel, text) =>
        val loc = page.locator(sel).filter(new Locator.FilterOptions().setHasText(text))
        loc.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED).setTimeout(timeout))
        if loc.count() == 0 then Some(s"no element matching '$sel' contains text '$text'") else None
      }.flatten
    case SelectorTarget.TargetList(items) =>
      items.collectFirst { item => assertPresent(page, item, timeout) }.flatten

  /** For `no`: immediate presence check — true if any target is currently present. */
  private def present(page: Page, t: SelectorTarget): Boolean = t match
    case SelectorTarget.Css(sel) => page.querySelector(sel) != null
    case SelectorTarget.TextObject(items) => items.exists { case (sel, text) =>
      page.locator(sel).filter(new Locator.FilterOptions().setHasText(text)).count() > 0 }
    case SelectorTarget.TargetList(items) => items.exists(present(page, _))

  // ── helpers ───────────────────────────────────────────────────────────────────────────────
  private def resolveUrl(baseUri: String, path: String): String =
    if path.startsWith("http://") || path.startsWith("https://") then path
    else java.net.URI.create(baseUri).resolve(path).toString

  /** Reduce a PlaywrightException's verbose `Error { message='…' … }` blob to the message line. */
  private def concise(e: PlaywrightException): String =
    val m = e.getMessage
    m.linesIterator.map(_.trim).find(_.startsWith("message="))
      .map(_.stripPrefix("message=").stripPrefix("'").stripSuffix("'").trim)
      .getOrElse(if m.indexOf('\n') < 0 then m else m.substring(0, m.indexOf('\n')).trim)

  private def isTruthy(v: Any): Boolean = v match
    case null => false
    case b: Boolean => b
    case n: Number => n.doubleValue() != 0.0
    case s: String => s.nonEmpty
    case _ => true
end Runner
