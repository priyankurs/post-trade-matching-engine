package posttrade.matching

import cats.effect.IO
import fs2.Stream
import munit.CatsEffectSuite
import posttrade.matching.Fixtures.*
import posttrade.matching.engine.*

class MatchingEngineSuite extends CatsEffectSuite:

  test("concurrent internal and broker feeds produce one match per pair") {
    val trades = (1 to 200).toList.map(i => economics(quantity = BigDecimal(i)))
    val internalFeed = Stream.emits(trades.zipWithIndex.map((e, i) => internal(s"I$i", e))).covary[IO]
    val brokerFeed   = Stream.emits(trades.zipWithIndex.map((e, i) => broker(s"B$i", e))).covary[IO]

    for
      engine  <- MatchingEngine.create[IO](ToleranceConfig())
      results <- internalFeed.merge(brokerFeed).through(MatchingEngine.window(engine)).compile.toList
      open    <- engine.openCount
    yield
      assertEquals(results.size, 200)
      assert(results.forall(_.status == MatchStatus.Matched))
      assertEquals(open, 0)
  }

  test("cut-off empties the book") {
    for
      engine <- MatchingEngine.create[IO](ToleranceConfig())
      _      <- engine.submit(internal("I1", economics()))
      before <- engine.openCount
      out    <- engine.cutoff
      after  <- engine.openCount
    yield
      assertEquals(before, 1)
      assertEquals(out.map(_.status), List(MatchStatus.Unmatched))
      assertEquals(after, 0)
  }
