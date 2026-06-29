package scalapage.cli.toolchain

import java.io.{File, FileOutputStream}
import java.nio.file.Files
import scala.io.Source
import org.snakeyaml.engine.v2.api.{Load, LoadSettings}
import scala.jdk.CollectionConverters.*

/** The page compile pipeline (Architecture.md §Build pipeline), driven from the JVM launcher.
  *
  * `compileProject` discovers every page `.scala` under `root`, preprocesses each into a `Page_*`
  * module, emits a `Pages` route table + a routing-aware `ClientMain`, and links the lot via
  * `scala-cli package --js` into one browser bundle. The bundle references snabbdom as a global
  * (no Node/bundler). The client `Router` resolves `location.pathname` to a page module; SPA
  * navigation is handled in `SpaNav` (feature 015). */
object CompilePipeline:
  /** Compile all pages under `root` into a JS bundle in `workDir`. */
  def compileProject(root: File, workDir: File, mode: String): Either[String, File] =
    workDir.mkdirs()
    val home = ScalaCli.home()
    for f <- sourceFiles(home) do copyStripped(f, new File(workDir, f.getName))

    val pages = discoverPages(root)
    if pages.isEmpty then return Left(s"no page files found under ${root.getCanonicalPath}")

    for (route, file) <- pages do
      val objName = objNameFor(route)
      val wrap = new File(workDir, objName + ".scala")
      try scalapage.toolchain.Preprocess.main(Array(file.getAbsolutePath, wrap.getAbsolutePath, objName))
      catch case e: Throwable => return Left(s"preprocess failed for ${file.getName}: ${e.getMessage}")

    val layoutFile = new File(root, "layout.scala")
    val hasLayout = layoutFile.isFile
    if hasLayout then
      val lwrap = new File(workDir, "LayoutPage.scala")
      try scalapage.toolchain.Preprocess.main(Array(layoutFile.getAbsolutePath, lwrap.getAbsolutePath, "Layout", "scalapage.runtime.LayoutHost"))
      catch case e: Throwable => return Left(s"preprocess failed for layout.scala: ${e.getMessage}")

    val components = discoverComponents(root)
    for (pascalName, file) <- components do
      val wrap = new File(workDir, pascalName + ".scala")
      try scalapage.toolchain.Preprocess.main(Array(file.getAbsolutePath, wrap.getAbsolutePath, pascalName, "scalapage.runtime.Component"))
      catch case e: Throwable => return Left(s"preprocess failed for ${file.getName}: ${e.getMessage}")

    val namedLayouts = discoverNamedLayouts(root)
    for (kebab, file) <- namedLayouts do
      val pascal = kebabToPascal(kebab)
      val wrap = new File(workDir, pascal + ".scala")
      try scalapage.toolchain.Preprocess.main(Array(file.getAbsolutePath, wrap.getAbsolutePath, pascal, "scalapage.runtime.LayoutHost"))
      catch case e: Throwable => return Left(s"preprocess failed for layout ${file.getName}: ${e.getMessage}")

    val dirLayouts = discoverDirLayouts(root)
    for (dirName, file) <- dirLayouts do
      val pascal = dirLayoutObjName(dirName)
      val wrap = new File(workDir, pascal + ".scala")
      try scalapage.toolchain.Preprocess.main(Array(file.getAbsolutePath, wrap.getAbsolutePath, pascal, "scalapage.runtime.LayoutHost"))
      catch case e: Throwable => return Left(s"preprocess failed for dir layout ${file.getName}: ${e.getMessage}")

    writeFile(new File(workDir, "Pages.scala"), pagesTableSource(pages))
    writeFile(new File(workDir, "Layouts.scala"), layoutsSource(hasLayout, namedLayouts.map((k, _) => (k, kebabToPascal(k))), dirLayouts.map((k, f) => (k, dirLayoutObjName(k)))))
    generateI18n(root, workDir)
    writeFile(new File(workDir, "ClientMain.scala"), clientMainSource)
    writeFile(new File(workDir, "project.scala"),
      s"""//> using scala "3.8.3"
         |//> using platform scala-js
         |//> using jsModuleKind CommonJS
         |//> using mainClass "ClientMain"
         |//> using options -language:dynamics -nowarn -scalajs-mapSourceComments
         |""".stripMargin)

    val bundle = new File(workDir, "bundle.js")
    val code = ScalaCli.run("--power", "package", workDir.getAbsolutePath,
      "--js", "--js-mode", mode, "-o", bundle.getAbsolutePath, "--force")
    if code == 0 && bundle.isFile then Right(bundle)
    else Left(s"scala-cli link failed (exit $code)")

  /** Discover page files: every `.scala` under `root` except `layout.scala` and build artifacts.
    * Route = relative path without extension; the root `page.scala` is the index route `/`. */
  private def discoverPages(root: File): List[(String, File)] =
    def skipDir(name: String): Boolean =
      name.startsWith("scalapage-") || name.endsWith("-work") || name == "dist" ||
      name == ".scala-build" || name == "target" || name == "node_modules" || name == "scaffolds" ||
      name == "components" || name == "layouts"
    def walk(d: File): List[File] =
      Option(d.listFiles).getOrElse(Array.empty[File]).toList.flatMap { f =>
        if f.isDirectory then (if skipDir(f.getName) then Nil else walk(f))
        else if f.isFile && f.getName.endsWith(".scala") && f.getName != "layout.scala" then List(f)
        else Nil
      }
    walk(root).map { f =>
      val rel = root.toPath.relativize(f.toPath).toString.replace('\\', '/')
      val noExt = rel.substring(0, rel.length - ".scala".length)
      val route = if noExt == "page" then "/" else "/" + noExt
      (route, f)
    }

  private def objNameFor(route: String): String =
    val r = route.stripPrefix("/")
    "Page_" + (if r.isEmpty then "root" else r.map(c => if c.isLetterOrDigit then c else '_'))

  private def pagesTableSource(pages: List[(String, File)]): String =
    val entries = pages.map { (route, _) => s"""    "${escape(route)}" -> ${objNameFor(route)}""" }.mkString(",\n")
    s"""import scalapage.runtime.*
       |import scala.scalajs.js
       |object Pages:
       |  val routes: js.Dictionary[Page] = js.Dictionary(
       |$entries
       |  )
       |  private def norm(probe: String): String = probe.stripSuffix(".scala")
       |  def exists(probe: String): Boolean =
       |    val n = norm(probe)
       |    try { routes(n); true } catch case _: Throwable => false
       |  def moduleFor(probe: String): Page = routes(norm(probe))
       |""".stripMargin

  /** Discover component files under `root/components/` (kebab-name.scala → PascalCase object). */
  private def discoverComponents(root: File): List[(String, File)] =
    val compDir = new File(root, "components")
    if !compDir.isDirectory then Nil
    else Option(compDir.listFiles(f => f.isFile && f.getName.endsWith(".scala")))
      .getOrElse(Array.empty[File]).toList.map { f =>
        val kebab = f.getName.substring(0, f.getName.length - ".scala".length)
        (kebabToPascal(kebab), f)
      }

  private def dirLayoutObjName(dirPrefix: String): String =
    "DirLayout_" + dirPrefix.stripPrefix("/").map(c => if c.isLetterOrDigit then c else '_')

  private def kebabToPascal(kebab: String): String =
    kebab.split("[^a-zA-Z0-9]").filter(_.nonEmpty)
      .map(w => w.head.toUpper.toString + w.tail).mkString

  private def layoutsSource(hasLayout: Boolean, named: List[(String, String)], dirLayouts: List[(String, String)]): String =
    val entry = if hasLayout then "Some(Layout)" else "None"
    val namedEntries = named.map { (kebab, pascal) => s"""    "$kebab" -> $pascal""" }.mkString(",\n")
    val namedDict = if named.isEmpty then "js.Dictionary()" else s"js.Dictionary(\n$namedEntries\n  )"
    val dirEntries = dirLayouts.map { (dir, pascal) => s"""    "$dir" -> $pascal""" }.mkString(",\n")
    val dirDict = if dirLayouts.isEmpty then "js.Dictionary()" else s"js.Dictionary(\n$dirEntries\n  )"
    s"""import scalapage.runtime.*
       |import scala.scalajs.js
       |object Layouts:
       |  val active: Option[LayoutHost] = $entry
       |  val named: js.Dictionary[LayoutHost] = $namedDict
       |  val byDir: js.Dictionary[LayoutHost] = $dirDict
       |""".stripMargin

  /** Discover named layout files under `root/layouts/` (kebab-name.scala → File). */
  private def discoverNamedLayouts(root: File): List[(String, File)] =
    val layDir = new File(root, "layouts")
    if !layDir.isDirectory then Nil
    else Option(layDir.listFiles(f => f.isFile && f.getName.endsWith(".scala")))
      .getOrElse(Array.empty[File]).toList.map { f =>
        val kebab = f.getName.substring(0, f.getName.length - ".scala".length)
        (kebab, f)
      }

  /** Discover directory-level layout.scala files recursively under root (not root itself).
    * Returns (dirPrefix, File) pairs for every ancestor directory containing layout.scala. */
  private def discoverDirLayouts(root: File): List[(String, File)] =
    def walk(dir: File, prefix: String): List[(String, File)] =
      Option(dir.listFiles(_.isDirectory)).getOrElse(Array.empty[File]).toList.flatMap { sub =>
        val name = sub.getName
        if name.startsWith("scalapage-") || name.endsWith("-work") || name == "dist" ||
          name == ".scala-build" || name == "target" || name == "node_modules" || name == "scaffolds" ||
          name == "components" || name == "layouts" then Nil
        else
          val subPrefix = prefix + "/" + name
          val lf = new File(sub, "layout.scala")
          val here = if lf.isFile then List((subPrefix, lf)) else Nil
          here ++ walk(sub, subPrefix)
      }
    walk(root, "")

  private def sourceFiles(home: File): Seq[File] =
    listScala(new File(home, "runtime")) ++ listScala(new File(home, "macro"))
  private def listScala(d: File): Seq[File] =
    Option(d.listFiles(f => f.isFile && f.getName.endsWith(".scala"))).getOrElse(Array.empty[File]).toSeq

  private def copyStripped(src: File, dst: File): Unit =
    val content = Source.fromFile(src)
    val lines =
      try content.getLines().filterNot(_.trim.startsWith("//> using")).mkString("\n")
      finally content.close()
    val out = new FileOutputStream(dst)
    try out.write((lines + "\n").getBytes("UTF-8")) finally out.close()

  private def writeFile(f: File, content: String): Unit =
    val fos = new FileOutputStream(f)
    try fos.write(content.getBytes("UTF-8")) finally fos.close()

  private def escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

  /** Parse `root/i18n.yaml` (if present) and generate `I18nGlobal.scala` with `T.load` calls per
    * language. Always generates the file (empty `init()` if no yaml) so `ClientMain` can call it. */
  private def generateI18n(root: File, workDir: File): Unit =
    val yamlFile = new File(root, "i18n.yaml")
    val loads =
      if !yamlFile.isFile then ""
      else
        val content = Source.fromFile(yamlFile).mkString
        try
          val parsed = new Load(LoadSettings.builder().build())
            .loadFromString(content).asInstanceOf[java.util.Map[String, Any]]
          // Extract lang_default if present
          val langDefault = try Option(parsed.get("lang_default")).map(String.valueOf) catch case _: Throwable => None
          val langLoads = parsed.asScala.flatMap { (lang, entries) =>
            if lang == "lang_default" then None
            else entries match
              case em: java.util.Map[String, Any] @unchecked =>
                val pairs = em.asScala.map { (k, v) =>
                  s""""${escape(k)}" -> "${escape(String.valueOf(v))}" """
                }.mkString(", ")
                Some(s"""    T.load("$lang", js.Dynamic.literal($pairs))""")
              case _ => None
          }.mkString("\n")
          val setDefault = langDefault.map(ld => s"""    T.defaultLang = "$ld"""").getOrElse("")
          langLoads + (if setDefault.nonEmpty then "\n" + setDefault else "")
        catch case _: Throwable => ""
    writeFile(new File(workDir, "I18nGlobal.scala"),
      s"""import scalapage.runtime.*
         |import scala.scalajs.js
         |object I18nGlobal:
         |  def init(): Unit = ${if loads.isEmpty then "()" else "\n" + loads}
         |""".stripMargin)

  /** Routing-aware browser entry: resolve `location.pathname` → page module, render, wire SPA nav. */
  private val clientMainSource: String =
    """import scalapage.runtime.*
      |import scala.scalajs.js
      |object ClientMain:
      |  def main(args: Array[String]): Unit =
      |    val doc = js.Dynamic.global.document
      |    val mount = doc.createElement("div").asInstanceOf[js.Dynamic]
      |    mount.setAttribute("id", "__scalapage_root")
      |    doc.body.appendChild(mount)
      |    var last: js.Any = mount
      |    val patch = scalapage.runtime.VNode.defaultPatch()
      |    var currentPage: Page = null
      |    var currentFile: String = ""
      |    def renderPage(): Unit =
      |      val pageContent =
      |        try currentPage.render
      |        catch case e: Throwable =>
      |          js.Dynamic.global.console.error("scalapage: render error: " + e.toString)
      |          scalapage.runtime.Node.Tag("pre", Map("class" -> "__scalapage_err"), List(scalapage.runtime.Node.Text(String.valueOf(e))))
      |      val activeLayout: Option[scalapage.runtime.LayoutHost] =
      |        if currentPage.layoutDisabled then None
      |        else if currentPage.layoutName != null then
      |          try Some(Layouts.named(currentPage.layoutName)) catch case _: Throwable => None
      |        else Layouts.active
      |      var content = pageContent
      |      val stripped = currentFile.stripSuffix(".scala")
      |      Layouts.byDir.keys.foreach { dirPrefix =>
      |        if stripped.startsWith(dirPrefix + "/") then
      |          try
      |            val inner = Layouts.byDir(dirPrefix)
      |            inner.bindSlot(content); content = inner.render
      |          catch case _: Throwable => ()
      |      }
      |      activeLayout match
      |        case Some(layout) => layout.bindSlot(content); content = layout.render
      |        case None => ()
      |      val root0 = content
      |      val root = if currentPage.cssScopeVal != null then
      |        root0 match
      |          case t: scalapage.runtime.Node.Tag => t.copy(attrs = t.attrs.updated("data-sp", currentPage.cssScopeVal))
      |          case other => other
      |      else root0
      |      val v = scalapage.runtime.VNode.from(root)
      |      patch(last, v); last = v
      |      val title = currentPage.pageTitle
      |      val layoutTitle = activeLayout.flatMap(l => Some(l.pageTitle)).filter(_.nonEmpty)
      |      val combined = (title, layoutTitle) match
      |        case (t, Some(lt)) if t.nonEmpty => t + " — " + lt
      |        case (t, _) if t.nonEmpty => t
      |        case (_, Some(lt)) => lt
      |        case _ => null
      |      if combined != null then js.Dynamic.global.document.title = combined
      |    var currentPath: String = ""
      |    def goto(pathname: String): Unit =
      |      val isNavigation = pathname != currentPath
      |      currentPath = pathname
      |      if isNavigation then
      |        if currentPage != null then currentPage.runDispose()
      |        scalapage.runtime.Rest.abortAll()
      |        scalapage.runtime.Component.clearKeyScopes()
      |        $page.path = pathname
      |        $titles.reset()
      |      val (file, pageArgs) = scalapage.runtime.Router.resolveRoute(pathname, Pages.exists)
      |      currentPage =
      |        try Pages.moduleFor(file)
      |        catch case _: Throwable => scalapage.runtime.Builtin404
      |      currentFile = file
      |      currentPage.scope.setArgs(js.Array(pageArgs*))
      |      $page.setArgs(js.Array(pageArgs*))
      |      currentPage.resetForRender()
      |      currentPage.guardLang = $user.lang
      |      currentPage.guardRoles = $user.roles
      |      scalapage.runtime.Component.currentPageScopeData = currentPage.scope.dataJs
      |      $scope.data = currentPage.scope.dataJs
      |      currentPage.onRerender = () => renderPage()
      |      Layouts.active.foreach(_.onRerender = () => renderPage())
      |      renderPage()
      |      $titles.reset()
      |      $titles.push(currentPage.pageTitle, currentPage.pageHref)
      |      if currentPage.layoutName != null then
      |        try $titles.push(Layouts.named(currentPage.layoutName).pageTitle, null) catch case _: Throwable => ()
      |      else Layouts.active.foreach(l => $titles.push(l.pageTitle, l.pageHref))
      |      val title = $titles.foldTitle(" — ")
      |      if title.nonEmpty then js.Dynamic.global.document.title = title
      |    I18nGlobal.init()
      |    goto(doc.location.pathname.toString)
      |    scalapage.runtime.Router.onNavigate = goto
      |    T.onChange = () => goto(js.Dynamic.global.location.pathname.toString)
      |    scalapage.runtime.Component.rerenderFn = () => goto(js.Dynamic.global.location.pathname.toString)
      |    scalapage.runtime.Rest.onUnauthorized = () => $user.logout()
      |    scalapage.runtime.Rest.onAuthHeaderFn = () => $user.authHeader
      |    doc.addEventListener("click", (e: js.Dynamic) => scalapage.runtime.SpaNav.maybeIntercept(e, goto))
      |    js.Dynamic.global.addEventListener("popstate", (_: js.Dynamic) => goto(js.Dynamic.global.location.pathname.toString))
      |""".stripMargin
