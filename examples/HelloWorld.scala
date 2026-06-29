object HelloWorld extends scalapage.runtime.Page { def render: scalapage.runtime.Node = scalapage.runtime.template {
this.button(onclick = () => this.count = this.count + 1):
  this.span(this.count)
} }
