//> using scala "3.3.8"
//> using mainClass "scalapage.cli.Cli"
// The launcher is an end-user tool — keep its run-time compile output clean.
//> using options -nowarn
// The scaffold templates are body-only ScalaPage source (verbatim resources copied by `init`),
// not compilable Scala — exclude them from the build and ship them as classpath resources instead.
//> using exclude "scaffolds/*"
//> using resourceDir "scaffolds"
// Feature 019 (Testing) — JVM-native YAML parse + JVM-native headless browser. No Node, no sbt.
//> using dep "org.snakeyaml:snakeyaml-engine:3.0.1"
//> using dep "com.microsoft.playwright:playwright:1.61.0"
