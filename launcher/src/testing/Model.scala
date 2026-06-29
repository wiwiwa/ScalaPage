package scalapage.cli.testing

/** Pure-data model for the declarative browser-test DSL (feature 019, data-model.md).
  *
  * The DSL is language-agnostic and runtime-independent (FR-003): `TestParser` produces this model
  * from YAML, `Runner` walks it driving a browser through DOM/web APIs only. No Scala.js /
  * `template`-macro / `js.Dynamic` coupling lives here. */

/** The subject of a `has` / `no` / `wait` assertion — exactly three forms (FR-006). */
enum SelectorTarget:
  /** Form 1: a CSS selector. */
  case Css(selector: String)
  /** Form 2: one or more `(selector, requiredText)` pairs in YAML order; an element matching
    * `selector` whose text **contains** `requiredText` passes; all entries must pass. */
  case TextObject(items: List[(String, String)])
  /** Form 3: a list of `Css` / `TextObject` items evaluated in order; all must pass. */
  case TargetList(items: List[SelectorTarget])

/** One step in a case. The closed action set (FR-005 / research R5); no kind outside this enum. */
enum Action:
  case Goto(url: String)
  case Fill(items: List[(String, String)])
  case Select(items: List[(String, String)])
  case Click(selector: String)
  case Url(expected: String)
  case Has(target: SelectorTarget)
  case No(target: SelectorTarget)
  case Wait(target: SelectorTarget)
  case Status(code: Int)
  case Js(expr: String)
  /** Per-test timeout override; lifted into [[TestCase.timeout]] by the parser rather than run as
    * a sequential step (research R7). */
  case Timeout(ms: Int)

/** A `GroupEntry` is a nested [[Group]] (YAML value was a map) or a leaf [[TestCase]] (a list). */
enum GroupEntry:
  case NestedGroup(g: Group)
  case LeafCase(c: TestCase)

/** A named container of nested groups and/or cases, in source order. */
final case class Group(name: String, entries: List[GroupEntry])

/** A leaf case: an ordered action sequence with an optional per-test timeout override. */
final case class TestCase(name: String, actions: List[Action], timeout: Option[Int]):
  /** Flattened name: ancestor-chain names + this case's name joined by `" > "` (FR-004). */
  def fullName(ancestors: List[String]): String = (ancestors :+ name).mkString(" > ")

/** A parsed `*.test.yaml` file. The root group's name is the file stem (or `""`). */
final case class TestFile(path: String, root: Group)
