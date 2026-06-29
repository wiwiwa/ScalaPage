import scalapage.runtime.Router

object RouterMain:
  def main(args: Array[String]): Unit =
    // synthetic file set — simulate which page files exist
    def check(expectExists: String*)(path: String): Boolean = expectExists.contains(path)

    def run(label: String, files: String*): Unit =
      val (file, pargs) = Router.resolveRoute("/system/user/1/edit", check(files*))
      println(f"$label%-28s -> $file  args=${pargs.mkString("[", ",", "]")}")

    run("exact exists",          "/system/user/1/edit.scala")
    run("show.scala exists",     "/system/user/1/edit/show.scala")
    run("peel to /1.scala",      "/system/user/1.scala")
    run("peel to /user.scala",   "/system/user.scala")
    run("peel to /system.scala", "/system.scala")
    run("no match -> 404")  // no files
