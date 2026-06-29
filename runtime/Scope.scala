package scalapage.runtime

import scala.scalajs.js

/** The page's reactive state — a JS object (Principle II: js.Dynamic scope).
  *  apply returns Any (compatible with existing demos); Page.selectDynamic casts to js.Dynamic
  *  for bare-read arithmetic via Extensions.
  *
  *  Lifecycle (`$init`): `$init` is `true` from creation until the `init` closure completes, then
  *  cleared (feature 007). Writes while `$init` bypass `onChange` (the rerender schedule) — the
  *  first render is already underway, so init defaults land in the initial VNode with no extra
  *  re-render and no render loop (research R2). `$init` is `$`-prefixed → reserved framework
  *  global, so future REST/SSE `$*` merges skip it (constitution Security by default). */
final class Scope(val onChange: () => Unit = () => ()):
  private val data: js.Dynamic = js.Dynamic.literal()
  data.updateDynamic("$init")(true)   // set true at creation (R1); cleared after a successful `init`
  def apply(name: String): Any =
    val v = data.selectDynamic(name)
    if !js.isUndefined(v) then v else SafeUndef
  val UndefinedDynamic: js.Dynamic = js.Dynamic.literal("__undef" -> true)
  def inInit: Boolean = data.selectDynamic("$init").asInstanceOf[Boolean]
  def endInit(): Unit = data.updateDynamic("$init")(false)   // only after a successful init run (R5: not on throw)
  /** Reset the scope for a new lifetime: clear all data and re-set `$init` so `init` re-runs
    * on the next render (feature 007 US3 — scope recreation on route navigation). */
  def reset(): Unit =
    data.asInstanceOf[js.Object].asInstanceOf[js.Dynamic]  // clear by replacing underlying data
    // Re-create the data object fresh
    freshData()
  private def freshData(): Unit =
    // We can't reassign `data` (it's a val), so we delete all keys and re-set $init
    val keys = js.Object.keys(data.asInstanceOf[js.Object])
    keys.foreach { k => try js.special.delete(data, k) catch case _: Throwable => () }
    data.updateDynamic("$init")(true)
  def write(name: String, v: Any): Unit =
    data.updateDynamic(name)(v.asInstanceOf[js.Any])
    if !inInit then onChange()   // init-time writes bypass the scheduler (R2)
  def has(name: String): Boolean = !js.isUndefined(data.selectDynamic(name))
  /** Expose the raw `js.Dynamic` data (for `$parentScope` cross-scope access). */
  def dataJs: js.Dynamic = data
  /** Set `$page.args` (the route's unmatched segments) without scheduling a re-render.
    * The page reads `args` bare in its body via selectDynamic. */
  def setArgs(values: js.Array[String]): Unit = data.updateDynamic("args")(values)
  override def toString: String = data.toString

/** Child accumulator for the `template` macro — a stack of child lists + receiver nodes.
  * `pushRcv`/`popRcv` evaluate the receiver BEFORE children (fixes the form-host timing gap so
  * `FormScope.active` is set before children's `selectDynamic("rest")` calls fire). */
object currentScope:
  private val stack = scala.collection.mutable.Stack[List[Node]]()
  private val rcvStack = scala.collection.mutable.Stack[Node]()
  def push(): Unit = stack.push(Nil)
  def pushRcv(rcv: Node): Unit = rcvStack.push(rcv)
  def append(n: Any): Unit = stack.push(stack.pop() :+ toNode(n))
  def pop(): List[Node] = stack.pop()
  def popRcv(): Node = rcvStack.pop()
  def root(): Node = Node.Tag("root", Map.empty, stack.pop())
  def buildParent(parent: Node, kids: List[Node]): Node = parent match
    case t: Node.Tag if t.name == "form" =>
      scalapage.runtime.FormScope.active = null   // restore page scope after form children
      t.copy(children = kids)
    case t: Node.Tag => t.copy(children = kids)
    case ci: ComponentInstance => ci.comp.renderWithSlot(ci.props, kids)   // slot projection
    case other       => other
  def toNode(x: Any): Node = x match
    case n: Node => n
    case _       => Node.Text(String.valueOf(x))

  def runForeach(coll: Any, f: Any): Unit =
    if coll != null then
      val fn = f.asInstanceOf[Function1[Any, Any]]
      def step(item: Any): Unit = append(fn(item))
      coll match
        case it: Iterable[_] => it.foreach(step)
        case other =>
          if js.Array.isArray(other.asInstanceOf[js.Any]) then
            other.asInstanceOf[js.Array[js.Any]].foreach(step)   // a JS array from the scope
          else step(other)   // a single value: apply once

/** Safe-access sentinel — a `js.Dynamic` empty object returned by `Scope.apply` for missing keys.
  * Property reads on it return `undefined` (never throws `TypeError`). Falsy in conditionals
  * via the `Conversion[js.Dynamic, Boolean]` in Extensions.scala (feature 005 FR-003). */
object SafeUndef:
  val value: js.Dynamic = js.Dynamic.literal()
