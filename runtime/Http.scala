package scalapage.runtime

import scala.scalajs.js
import scala.scalajs.js.annotation.*

/** Minimal Node http facade for the dev server (production launcher shells out to scala-cli). */
@JSImport("http", JSImport.Namespace)
@js.native
object NodeHttp extends js.Object:
  def createServer(listener: js.Function2[js.Dynamic, js.Dynamic, Unit]): js.Dynamic = js.native
