import scala.scalajs.js

/** `$page` — framework global for page-scoped data (feature 008 surface, feature 015 args).
  * `$page.args` is the current route's unmatched segments as a typed `js.Array[String]` —
  * indexable (`$page.args(0)`), `.length`, iterable. Set by `ClientMain` per route.
  * `$page.path` is the current pathname. */
object $page:
  private var a: js.Array[String] = js.Array()
  var path: String = "/"
  def args: js.Array[String] = a
  def setArgs(values: js.Array[String]): Unit = a = values

/** `$scope` — self-reference to the current scope's raw `js.Dynamic` data (feature 008).
  * Enables computed/dynamic field access: `$scope.someKey` reads the underlying scope data. */
object $scope:
  var data: js.Dynamic = js.Dynamic.literal()
  def apply(key: String): js.Dynamic = data.selectDynamic(key).asInstanceOf[js.Dynamic]

/** `$titles` — framework global: the reactive title chain (innermost-first), set by `ClientMain`
  * after each render. Each entry is `{label, href?}`. Layouts iterate `$titles` for breadcrumbs. */
object $titles:
  private var entries: js.Array[js.Dynamic] = js.Array()
  def items: js.Array[js.Dynamic] = entries
  def reset(): Unit = entries = js.Array()
  def push(label: String, href: String): Unit =
    if label != null && label.nonEmpty then
      val e = js.Dynamic.literal("label" -> label)
      if href != null && href.nonEmpty then e.updateDynamic("href")(href)
      entries.unshift(e)   // innermost-first (insert at beginning)
  def foldTitle(sep: String): String =
    entries.map(_.label.toString).mkString(sep)

/** `$routeChain` — the resolved layout→page chain (array of file paths, outermost-first).
  * `$routeIndex` — the index of the current host in the chain (0 = outermost). */
object $routeChain:
  var paths: js.Array[String] = js.Array("/")
object $routeIndex:
  var index: Int = 0
