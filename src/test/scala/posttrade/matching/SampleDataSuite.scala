package posttrade.matching

import cats.effect.IO
import fs2.io.file.{Files, Path}
import munit.CatsEffectSuite
import posttrade.matching.domain.Source
import posttrade.matching.engine.*
import posttrade.matching.io.Csv

/** End-to-end check against the files in sample-data/, so the README output stays honest. */
class SampleDataSuite extends CatsEffectSuite:

  private def load(file: String, source: Source) =
    Files[IO]
      .readUtf8Lines(Path(s"sample-data/$file"))
      .zipWithIndex
      .drop(1)
      .filter(_._1.trim.nonEmpty)
      .map { case (line, i) => Csv.parseTrade(source, i.toInt + 1, line) }
      .collect { case Right(r) => r }

  test("sample files produce one of every outcome") {
    for
      engine  <- MatchingEngine.create[IO](ToleranceConfig())
      results <- (load("internal-trades.csv", Source.Internal) ++ load("broker-confirms.csv", Source.Broker))
                   .through(MatchingEngine.window(engine))
                   .compile
                   .toList
    yield
      val byStatus = results.groupBy(_.status).view.mapValues(_.size).toMap
      assertEquals(byStatus.get(MatchStatus.Matched), Some(2))                // AAPL 1:1, SAP block 1:many
      assertEquals(byStatus.get(MatchStatus.MatchedWithinTolerance), Some(1)) // MSFT commission
      assertEquals(byStatus.get(MatchStatus.Mismatched), Some(2))             // BAE price, BNP settle date
      assertEquals(byStatus.get(MatchStatus.Unmatched), Some(1))              // Shell, no confirm
      assertEquals(byStatus.get(MatchStatus.Alleged), Some(1))                // AMZN, not on our books
  }

  test("invalid ISIN line is rejected with its line number") {
    val bad = "INT-1008,BRKAUS33,FUND-A,US0378331006,BUY,10,189.25,USD,2026-12-15,2026-12-16,1892.50,0.95,1893.45"
    assertEquals(Csv.parseTrade(Source.Internal, 9, bad).left.map(_.line), Left(9))
  }
