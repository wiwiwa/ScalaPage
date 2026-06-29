package scalapage.runtime

import scala.scalajs.js

/** A reusable page-fragment resolved by kebab name (feature 009).
  *
  * **Props + isolation:** `MyTag(name = "x")` creates a fresh isolated `Scope` seeded with the
  * named-arg props. Missing props read as `undefined`. Two calls are independent.
  *
  * **Slot projection:** `MyTag(name = "x"): <children>` captures the caller's children and renders
  * them at the position chosen by the component's `slot()` call. Children evaluate in the caller's
  * scope (they were already lowered into a `List[Node]` before the component renders). */
abstract class Component extends Page:
  @volatile private var instScope: Scope = scope
  @volatile private var instSlot: List[Node] = Nil
  private var instSlotCalled: Boolean = false

  override def selectDynamic(name: String): js.Dynamic =
    if name == "rest" && scalapage.runtime.FormScope.active != null then
      scalapage.runtime.FormScope.active("rest").asInstanceOf[js.Dynamic]
    else instScope(name).asInstanceOf[js.Dynamic]
  override def updateDynamic(name: String)(v: Any): Unit = instScope.write(name, v)

  /** Override `init` to check the per-instance scope's `$init` (not the singleton Page scope), so
    * each keyed instance runs its own `init` exactly once. */
  override def init(body: => Unit): Unit =
    if instScope.inInit then
      body
      instScope.endInit()

  /** `slot()` — render the caller's projected children at this position. */
  def slot(): Unit =
    instSlotCalled = true
    instSlot.foreach(c => scalapage.runtime.currentScope.append(c))

  /** `MyTag(name = x, …)` / `MyTag()` → deferred [[ComponentInstance]] (rendered when
    * `buildParent` or `VNode.from` calls `renderWithSlot`). */
  override def applyDynamicNamed(name: String)(args: (String, Any)*): Node =
    if name == "apply" then
      val propsMap = args.toMap
      val restUrl = propsMap.get("rest").map(String.valueOf).orNull
      val filteredProps = args.filterNot { (k, _) => k == "rest" }.toMap
      // Store restUrl as a special prop so renderWithSlot can trigger fetch into component scope
      val propsWithRest = if restUrl != null then filteredProps + ("$restUrl" -> restUrl) else filteredProps
      new ComponentInstance(this, propsWithRest)
    else
      val captured = instScope
      super.applyDynamicNamed(name)(args.map { (k, v) => (k, wrapHandler(v, captured)) }*)

  /** Wrap event-handler lambdas to restore the instance scope before calling — so handler writes
    * (`count = count + 1`) land in the correct keyed scope, not the restored default. */
  private def wrapHandler(v: Any, captured: Scope): Any = v match
    case f: Function0[_] =>
      (() => { val s = instScope; instScope = captured; try f.apply() finally instScope = s; () }): Function0[Unit]
    case f: Function1[_, _] =>
      val fn = f.asInstanceOf[Function1[Any, Any]]
      ((e: Any) => { val s = instScope; instScope = captured; try fn(e) finally instScope = s; () }): Function1[Any, Unit]
    case other => other

  /** `MyTag()` (no props) → deferred instance. */
  override def applyDynamic(name: String)(args: Any*): Node =
    if name == "apply" then new ComponentInstance(this, Map.empty)
    else super.applyDynamic(name)(args*)

  /** Render with `props` (seeded into an isolated scope) and `slotContent` (the caller's children,
    * accessible via `slot()`). If `$key` is present in props, the scope is **persisted** across
    * re-renders keyed by that value — so reordering a list of components preserves each instance's
    * state (state follows identity, not position). Saves/restores the instance scope+slot. */
  private val keyScopes: js.Dictionary[Scope] = js.Dictionary()
  Component.register(this)
  def clearKeyScopesInternal(): Unit =
    keyScopes.keys.foreach { k => try js.special.delete(keyScopes.asInstanceOf[js.Object], k) catch case _: Throwable => () }

  def renderWithSlot(props: Map[String, Any], slotContent: List[Node]): Node =
    val key = props.get("$key").map(String.valueOf).orNull
    val s =
      if key != null then
        try keyScopes(key)
        catch case _: Throwable =>
          val fresh = new Scope(() => js.timers.setTimeout(0) {
            if Component.rerenderFn != null then Component.rerenderFn()
          }); keyScopes(key) = fresh; fresh
      else new Scope(() => js.timers.setTimeout(0) {
        if Component.rerenderFn != null then Component.rerenderFn()
      })
    // Seed props only when the scope is fresh (first render) — don't clobber component-local
    // mutations on re-renders (feature 009 FR-002 isolated scope).
    if s.inInit then
      props.foreach { (k, v) => if k != "$key" && k != "$restUrl" then s.write(k, v) }
      if key != null then s.write("key", key)
    val savedScope = instScope; val savedSlot = instSlot; val savedCalled = instSlotCalled
    instScope = s; instSlot = slotContent; instSlotCalled = false
    // Component rest attribute: fetch only on first scope creation (avoid infinite fetch/render loop)
    if s.inInit then
      props.get("$restUrl").map(String.valueOf).filter(_ != "null").foreach { ru =>
        Rest.loadInto(s, ru)
      }
    val result =
      try render finally { instScope = savedScope; instSlot = savedSlot; instSlotCalled = savedCalled }
    // Default slot placement: if slot() wasn't called, append children to the first Tag child of
    // the template root (the component's main element).
    if !instSlotCalled && slotContent.nonEmpty then
      result match
        case root: Node.Tag =>
          var appended = false
          root.copy(children = root.children.map {
            case t: Node.Tag if !appended =>
              appended = true; t.copy(children = t.children ++ slotContent)
            case other => other
          })
        case _ => result
    else result

object Component:
  /** Set by `ClientMain` — component-scope writes trigger a full page re-render (which re-renders
    * all components with their persisted scopes, reflecting updated state). */
  var rerenderFn: js.Function0[Unit] = null
  /** The current page's scope data — exposed as `$parentScope` inside components. */
  var currentPageScopeData: js.Dynamic = null

  /** Clear all keyed-component scopes (called by ClientMain on navigation to prevent leaks). */
  def clearKeyScopes(): Unit =
    // Each Component instance has its own keyScopes — iterate via a shared registry
    componentInstances.foreach(_.clearKeyScopesInternal())
  private val componentInstances: js.Array[Component] = js.Array()
  def register(comp: Component): Unit = componentInstances.push(comp)

/** A deferred component invocation (extends `Node` so the macro's child-block `case A` matches).
  * `Scope.buildParent` and `VNode.from` call `comp.renderWithSlot` to produce the actual tree. */
final class ComponentInstance(val comp: Component, val props: Map[String, Any]) extends Node
