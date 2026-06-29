package scalapage.runtime

import scala.scalajs.js
import scala.scalajs.js.annotation.*

/** snabbdom (locked VDOM) facade. snabbdom is loaded as a **browser global** via a `<script>` tag
  * (vendored at `launcher/assets/snabbdom.global.js`) so the Scala.js page bundle is browser-loadable
  * with no Node/bundler requirement at runtime (constitution: JVM-only dev/dist). */
@js.native
@JSGlobal("snabbdom")
object Snabbdom extends js.Object:
  def init(modules: js.Array[js.Any]): js.Function2[js.Any, js.Any, Unit] = js.native
  def h(sel: String, data: js.Object, children: js.Array[js.Any]): js.Any = js.native
  def h(sel: String, data: js.Object, text: String): js.Any = js.native
  def eventListenersModule: js.Any = js.native
  def attributesModule: js.Any = js.native

object VNode:
  /** Default init with eventlisteners + attributes modules (events fire through snabbdom). */
  def defaultPatch(): js.Function2[js.Any, js.Any, Unit] =
    Snabbdom.init(js.Array(Snabbdom.eventListenersModule, Snabbdom.attributesModule))

  /** Convert a ScalaPage Node tree into a snabbdom vnode.
   *  Routes `on*` attrs into snabbdom's `on` (event handlers); others into `attrs`. */
  def from(n: Node): js.Any = n match
    case ci: ComponentInstance => from(ci.comp.renderWithSlot(ci.props, Nil))   // deferred render
    case Node.Text(s)   => s.asInstanceOf[js.Any]
    case Node.Raw(html) =>
      // Verbatim HTML via snabbdom insert hook (sets innerHTML on a wrapper span)
      val data = js.Dynamic.literal(
        hook = js.Dynamic.literal(
          insert = { (vnode: js.Dynamic) => vnode.elm.innerHTML = html; () }: js.Function1[js.Dynamic, Unit]
        )
      )
      Snabbdom.h("span", data, js.Array())
    case Node.Tag(name, attrs, kids) =>
      val (onAttrs, otherAttrs) = attrs.toSeq.partition(_._1.startsWith("on"))
      val data = js.Dynamic.literal(
        on = js.Dictionary[js.Any](
          onAttrs.map { case (k, v) =>
            (k.substring(2).toLowerCase, v.asInstanceOf[js.Any])
          }*
        ).asInstanceOf[js.Any],
        attrs = js.Dictionary[String](
          otherAttrs.map { case (k, v) => (k, String.valueOf(v)) }*
        ).asInstanceOf[js.Any]
      )
      Snabbdom.h(name, data, js.Array(kids.map(from)*))
