ThisBuild / scalaVersion := "3.3.4"
ThisBuild / organization := "posttrade"
ThisBuild / version      := "0.1.0-SNAPSHOT"

val CatsVersion       = "2.12.0"
val CatsEffectVersion = "3.5.7"
val Fs2Version        = "3.11.0"

lazy val root = (project in file("."))
  .settings(
    name := "post-trade-matching-engine",
    libraryDependencies ++= Seq(
      "org.typelevel" %% "cats-core"         % CatsVersion,
      "org.typelevel" %% "cats-effect"       % CatsEffectVersion,
      "co.fs2"        %% "fs2-core"          % Fs2Version,
      "co.fs2"        %% "fs2-io"            % Fs2Version,
      "org.scalameta" %% "munit"             % "1.0.3" % Test,
      "org.typelevel" %% "munit-cats-effect" % "2.0.0" % Test,
      "org.scalameta" %% "munit-scalacheck"  % "1.0.0" % Test
    ),
    scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked", "-Wunused:imports"),
    Compile / run / fork := true
  )
