package scalapage.runtime

import scala.quoted.*

/** Post-typer `template` macro. Recursively lowers the body into currentScope appends.
  *  Child-blocks (`tag: { … }`) come in TWO shapes after Dynamic resolution:
  *   A: `X.apply(SeqLiteral(block))`     — `name(args):` form (.apply is varargs -> SeqLiteral wrap)
  *   B: `applyDynamic("name")(SeqLiteral(block))` — leaf `name:` form (Dynamic coalesces)
  *  `unwrap` peels Inlined / Typed / single-element SeqLiteral frames to reach the real Block.
  *
  *  `if`/`else` conditionals are lowered branch-by-branch so appends fire only when the branch is
  *  taken. The body type is `Any` (not `Node`) so a body whose last statement is an `if`-without-else
  *  (Unit) still type-checks before the macro runs.
  *
  *  `for x <- xs do tag(…)` desugars to `xs.foreach(x => tag(…))`; `foreach[U]` is polymorphic in
  *  the return type so the lambda (`A => Node`) type-checks. The macro intercepts the `foreach` call
  *  and delegates to [[scalapage.runtime.currentScope.runForeach]], which iterates the collection
  *  and appends each Node the lambda returns — the lambda body is NOT dissected (its tag calls
  *  produce Node values that runForeach appends). */
inline def template(inline body: Any): Node = ${ Template.lower('body) }

object Template:
  def lower(body: Expr[Any])(using q: Quotes): Expr[Node] =
    import q.reflect.*
    def unwrap(t: Term): Term = t match
      case Inlined(_, _, b)              => unwrap(b)
      case Typed(b, _)                   => unwrap(b)
      case Repeated(List(b: Term), _)    => unwrap(b)
      case other                         => other
    def stmtsOf(t: Term): List[Statement] =
      unwrap(t) match
        case Block(s, e) => (s :+ e).collect { case x: Statement => x }
        case other       => List(other)
    def appendExpr(t: Term): Term =
      '{ currentScope.append(${ t.asExprOf[Any] }) }.asTerm
    def unitExpr: Term = '{ () }.asTerm
    /** Lower a branch of control flow (`if`/`else`) to side-effecting appends: each statement in
      * the branch runs (appends firing conditionally); the branch value is Unit. */
    def lowerBranch(t: Term): Term =
      Block(stmtsOf(t).map(lowerStmt), unitExpr)
    def childBlockStats(block: Term): List[Statement] = stmtsOf(block).map(lowerStmt)
    def lowerChildBlock(rcv: Term, block: Term): Statement =
      // Receiver evaluated FIRST via pushRcv (by-value param) — so form hosts can set FormScope.active
      // before children render. Children then pop both: popRcv() gives the receiver, pop() the kids.
      val pushRcv = '{ currentScope.pushRcv(${ rcv.asExprOf[Node] }) }.asTerm
      val push = '{ currentScope.push() }.asTerm
      val done = '{ currentScope.append(currentScope.buildParent(currentScope.popRcv(), currentScope.pop())) }.asTerm
      Block(pushRcv :: push :: childBlockStats(block), done)
    def lowerLeafChildBlock(nameLit: Term, block: Term): Statement =
      val push = '{ currentScope.push() }.asTerm
      val done = '{ currentScope.append((Node.Tag(${ nameLit.asExprOf[String] }, Map.empty[String, Any], currentScope.pop()): Node)) }.asTerm
      Block(push :: childBlockStats(block), done)
    /** Detect a `foreach` call in any of its shapes and extract (collection, lambda):
      *   - native `rcv.foreach(fn)` (optionally under a TypeApply)
      *   - extension-curried `foreach(rcv)(fn)` — the js.Dynamic extension resolves to an `Ident("foreach")` */
    def isForeachRef(t: Term): Boolean = t match
      case Select(_, "foreach") => true
      case Ident("foreach")     => true
      case TypeApply(i, _)      => isForeachRef(i)
      case _                    => false
    def nativeReceiver(t: Term): Term = t match
      case Select(r, _)    => r
      case TypeApply(i, _) => nativeReceiver(i)
      case other           => other
    def foreachArgs(t: Term): Option[(Term, Term)] = t match
      case Apply(Apply(ref, List(rcv)), List(fn)) if isForeachRef(ref) => Some((rcv, fn))              // extension-curried
      case Apply(ref, List(fn)) if isForeachRef(ref)                   => Some((nativeReceiver(ref), fn)) // native
      case _                                                           => None
    def lowerStmt(t: Statement): Statement = t match
      case term: Term => lowerTerm(term)
      case other => other   // ValDef, DefDef, Import, etc. — pass through unchanged
    def lowerTerm(t: Term): Statement = t match
      // `tag: <children>` (no parens) → `this.tag.apply(block)` where `this.tag` is selectDynamic (js.Dynamic).
      // Rewrite to a leaf child-block so the bare-colon form renders like `tag(): <children>`.
      case Apply(Select(Apply(Select(_, "selectDynamic"), List(nameLit)), "apply"), List(blockArg)) =>
        lowerLeafChildBlock(nameLit, blockArg)
      case Apply(Select(rcv, "apply"), List(arg)) if rcv.tpe <:< TypeRepr.of[Node] =>
        lowerChildBlock(rcv, arg)   // `tag(...): <content>` child-block — content may be a Block, a single expr, or a for/foreach
      case Apply(Apply(Select(_, "applyDynamic"), List(nameLit)), List(blockArg)) =>
        (nameLit, unwrap(blockArg)) match
          case (Literal(_), b: Block) => lowerLeafChildBlock(nameLit, b)
          case _                      => appendExpr(t)
      case If(cond, thenp, elsep) =>
        If(cond, lowerBranch(thenp), lowerBranch(elsep))   // conditionals: lower each branch so appends fire only when taken
      case other if foreachArgs(other).isDefined =>
        // `for x <- xs do …` → xs.foreach(x => …): delegate to runForeach which iterates + appends.
        val (rcv, fn) = foreachArgs(other).get
        '{ scalapage.runtime.currentScope.runForeach(${ rcv.asExprOf[Any] }, ${ fn.asExprOf[Any] }) }.asTerm
      case _ if t.tpe <:< TypeRepr.of[Unit] => t   // Unit statements (assignments, init, etc.) — kept as-is
      case _ => appendExpr(t)
    val topAppends = stmtsOf(body.asTerm).map(lowerStmt)
    val push = '{ currentScope.push() }.asTerm
    Block(push :: topAppends, '{ currentScope.root() }.asTerm).asExprOf[Node]
