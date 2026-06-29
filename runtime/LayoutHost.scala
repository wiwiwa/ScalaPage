package scalapage.runtime

/** Layout host — a body-only `layout.scala` auto-applied around a page (feature 010, focused impl).
  *
  * The layout body calls `slot()` to render the page's content at the chosen position. The page's
  * rendered tree is bound as the slot content (by `ClientMain`) before the layout renders.
  *
  * `slot()` is a real member (not Dynamic `selectDynamic`) so `this.slot()` in the layout body
  * resolves correctly and its Node result is appended at the call site by the `template` macro.
  *
  * Note: the full spec adds named layouts (`layout("name")`), disable (`layout(None)`), nested
  * chains, and persistent layout scope across navigation — these land later. This impl delivers
  * the common case: one root layout wraps every page. */
trait LayoutHost extends Page:
  @volatile private var slotContent: Node = Node.Text("")
  /** Bind the page's rendered tree as this layout's slot content (called before layout render). */
  def bindSlot(n: Node): Unit = slotContent = n
  /** Render the page host at this position. */
  def slot(): Node = slotContent
