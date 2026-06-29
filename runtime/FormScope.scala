package scalapage.runtime

/** Per-host form scope pointer — set by `buildForm` when the form host is evaluated (before
  * children render, thanks to the macro's `pushRcv`-first evaluation order), cleared by
  * `buildParent` when the form's children are wrapped. `Page.selectDynamic` checks this for
  * `rest` reads so each form's children see their own `$rest` data. Single-threaded JS — no lock. */
object FormScope:
  var active: Scope = null
