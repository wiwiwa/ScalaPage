package scalapage.cli.testing

import org.snakeyaml.engine.v2.api.{Load, LoadSettings}
import scala.jdk.CollectionConverters.*

/** YAML → [[TestFile]] (feature 019, data-model.md / contracts/testing.md).
  *
  * Discriminates group entries by **value type** (list ⇒ [[TestCase]], map ⇒ nested [[Group]] —
  * no discriminator key). Preserves YAML source order throughout (SnakeYAML Engine loads mappings
  * as ordered `LinkedHashMap`s — research R1 / T008). Enforces the closed action set: any action
  * key outside `{goto, fill, select, click, url, has, no, wait, status, js, timeout}` ⇒ parse error.
  * A `timeout` action is lifted into [[TestCase.timeout]] (per-test override) rather than run as a
  * sequential step (research R7). */
object TestParser:
  /** Thrown on any malformed YAML / unsupported shape; the runner maps it to a non-zero exit. */
  final class ParseError(msg: String) extends RuntimeException(msg)
  private def fail(msg: String): Nothing = throw ParseError(msg)

  def parse(path: String, yaml: String): TestFile =
    val rootObj =
      try loadYaml(yaml)
      catch
        case e: ParseError => throw e
        case e: Throwable => fail(s"invalid YAML: ${e.getMessage}")
    rootObj match
      case m: java.util.Map[_, _] => TestFile(path, buildGroup(stem(path), m))
      case other => fail(s"top-level YAML must be a map (got ${kind(other)})")

  private def loadYaml(yaml: String): AnyRef =
    new Load(LoadSettings.builder().build()).loadFromString(yaml)

  private def buildGroup(name: String, m: java.util.Map[_, _]): Group =
    val entries = m.entrySet().iterator().asScala.map { e =>
      val key = String.valueOf(e.getKey)
      e.getValue match
        case _: java.util.List[_] => GroupEntry.LeafCase(buildCase(key, e.getValue.asInstanceOf[java.util.List[_]]))
        case _: java.util.Map[_, _] => GroupEntry.NestedGroup(buildGroup(key, e.getValue.asInstanceOf[java.util.Map[_, _]]))
        case null => fail(s"'$key': value is null (expected a list=case or map=group)")
        case other => fail(s"'$key': expected a list (case) or map (group), got ${kind(other)}")
    }.toList
    Group(name, entries)

  private def buildCase(name: String, list: java.util.List[_]): TestCase =
    val actions = list.iterator().asScala.map(buildAction).toList
    val timeoutOpt = actions.reverse.collectFirst { case Action.Timeout(ms) => ms } // last wins; per-test override
    val seq = actions.filterNot(_.isInstanceOf[Action.Timeout])
    TestCase(name, seq, timeoutOpt)

  private def buildAction(item: AnyRef): Action =
    item match
      case m: java.util.Map[_, _] =>
        if m.size() != 1 then fail(s"each action must be a single-key map (got ${m.size()} keys)")
        val e = m.entrySet().iterator().next()
        actionFrom(String.valueOf(e.getKey), e.getValue.asInstanceOf[AnyRef])
      case other => fail(s"each action must be a single-key map (got ${kind(other)})")

  private def actionFrom(key: String, v: AnyRef): Action = key match
    case "goto"    => Action.Goto(str(v, key))
    case "click"   => Action.Click(str(v, key))
    case "url"     => Action.Url(str(v, key))
    case "js"      => Action.Js(str(v, key))
    case "status"  => Action.Status(int(v, key))
    case "timeout" => Action.Timeout(int(v, key))
    case "fill"    => Action.Fill(pairs(v, key))
    case "select"  => Action.Select(pairs(v, key))
    case "has"     => Action.Has(target(v))
    case "no"      => Action.No(target(v))
    case "wait"    => Action.Wait(target(v))
    case other     => fail(s"unknown action '$other' (closed set: goto/fill/select/click/url/has/no/wait/status/js/timeout)")

  /** Selector-target forms: string ⇒ Css; map ⇒ TextObject (YAML order); list ⇒ TargetList. */
  private def target(v: Any): SelectorTarget = v match
    case s: String           => SelectorTarget.Css(s)
    case m: java.util.Map[_, _] => SelectorTarget.TextObject(pairs(m))
    case l: java.util.List[_]  => SelectorTarget.TargetList(
      l.iterator().asScala.map {
        case s: String           => SelectorTarget.Css(s)
        case m: java.util.Map[_, _] => SelectorTarget.TextObject(pairs(m))
        case other => fail(s"list target item must be a string or map (got ${kind(other.asInstanceOf[AnyRef])})")
      }.toList)
    case null => fail("selector target is null (expected string, map, or list)")
    case other => fail(s"selector target must be a string, map, or list (got ${kind(other.asInstanceOf[AnyRef])})")

  private def pairs(m: java.util.Map[_, _]): List[(String, String)] =
    m.entrySet().iterator().asScala.map(e => (String.valueOf(e.getKey), String.valueOf(e.getValue))).toList
  private def pairs(v: AnyRef, key: String): List[(String, String)] = v match
    case m: java.util.Map[_, _] => pairs(m)
    case other => fail(s"'$key' must be a map (got ${kind(other)})")
  private def str(v: AnyRef, key: String): String = v match
    case s: String => s
    case other => fail(s"'$key' must be a string (got ${kind(other)})")
  private def int(v: AnyRef, key: String): Int = v match
    case n: Number => n.intValue()
    case other => fail(s"'$key' must be an integer (got ${kind(other)})")

  private def stem(path: String): String =
    val n = new java.io.File(path).getName
    val dot = n.lastIndexOf('.')
    if dot > 0 then n.substring(0, dot) else n

  private def kind(v: AnyRef): String = v match
    case _: String => "string"
    case _: Number => "number"
    case _: Boolean => "boolean"
    case _: java.util.Map[_, _] => "map"
    case _: java.util.List[_] => "list"
    case null => "null"
    case _ => v.getClass.getSimpleName
end TestParser
