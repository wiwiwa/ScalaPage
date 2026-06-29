import scala.scalajs.js

/** Extension methods on js.Dynamic for arithmetic — enables `count + 1`, `count > 0`, etc.
  *  Default package so body-only pages (also default) resolve them without an import. */
extension (x: js.Dynamic)
  def +(y: Int): js.Dynamic = (x.asInstanceOf[Double] + y.toDouble).asInstanceOf[js.Dynamic]
  def -(y: Int): js.Dynamic = (x.asInstanceOf[Double] - y.toDouble).asInstanceOf[js.Dynamic]
  def *(y: Int): js.Dynamic = (x.asInstanceOf[Double] * y.toDouble).asInstanceOf[js.Dynamic]
  def >(y: Int): Boolean = x.asInstanceOf[Double] > y
  def <(y: Int): Boolean = x.asInstanceOf[Double] < y
  def >=(y: Int): Boolean = x.asInstanceOf[Double] >= y
  def <=(y: Int): Boolean = x.asInstanceOf[Double] <= y
  def toInt: Int = x.asInstanceOf[Double].toInt
  def toBool: Boolean = x.asInstanceOf[Boolean]
  def nonEmpty: Boolean = x.toString.length > 0

/** JS-native truthiness coercion for `if <scope value>` conditions — `Boolean(x)` matches
  * JavaScript's truthiness (0, "", null, undefined → false; else true). Inserted by the compiler
  * wherever a `js.Dynamic` meets a `Boolean` position. */
given Conversion[js.Dynamic, Boolean] with
  def apply(x: js.Dynamic): Boolean =
    js.Dynamic.global.Boolean(x).asInstanceOf[Boolean]
