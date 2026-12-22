package posttrade.matching

import cats.effect.{ExitCode, IO, IOApp}
import cats.syntax.all.*
import fs2.Stream
import fs2.io.file.{Files, Path}
import posttrade.matching.domain.{Source, TradeRecord}
import posttrade.matching.engine.{MatchingEngine, MatchResult, ToleranceConfig}
import posttrade.matching.io.Csv

/** Batch runner: matches an OMS extract against a broker confirmation extract and writes a break report.
  *
  * {{{
  * sbt "run sample-data/internal-trades.csv sample-data/broker-confirms.csv target/match-report.csv"
  * }}}
  *
  * The two inputs are merged concurrently, so arrival order is non-deterministic - the engine is order-independent.
  */
object Main extends IOApp:

  def run(args: List[String]): IO[ExitCode] =
    val internalPath = Path(args.lift(0).getOrElse("sample-data/internal-trades.csv"))
    val brokerPath   = Path(args.lift(1).getOrElse("sample-data/broker-confirms.csv"))
    val reportPath   = Path(args.lift(2).getOrElse("target/match-report.csv"))

    for
      engine  <- MatchingEngine.create[IO](ToleranceConfig())
      results <- records(internalPath, Source.Internal)
                   .merge(records(brokerPath, Source.Broker))
                   .through(MatchingEngine.window(engine))
                   .compile
                   .toList
      _       <- writeReport(reportPath, results)
      _       <- IO.println(Csv.summary(results))
      _       <- IO.println(s"Report written to $reportPath")
    yield ExitCode.Success

  private def records(path: Path, source: Source): Stream[IO, TradeRecord] =
    Files[IO]
      .readUtf8Lines(path)
      .zipWithIndex
      .drop(1) // header
      .filter { case (line, _) => line.trim.nonEmpty }
      .evalMapFilter { case (line, idx) =>
        Csv.parseTrade(source, idx.toInt + 1, line) match
          case Right(record) => IO.pure(record.some)
          case Left(err)     => IO.println(s"[$source] skipped line ${err.line}: ${err.message}").as(none[TradeRecord])
      }

  private def writeReport(path: Path, results: List[MatchResult]): IO[Unit] =
    val parent = path.parent.fold(IO.unit)(p => Files[IO].createDirectories(p))
    parent >>
      Stream
        .emits(Csv.ReportHeader :: results.map(Csv.reportLine))
        .intersperse("\n")
        .through(fs2.text.utf8.encode)
        .through(Files[IO].writeAll(path))
        .compile
        .drain
