package posttrade.matching

import munit.ScalaCheckSuite
import org.scalacheck.{Gen, Prop}
import posttrade.matching.Fixtures.*
import posttrade.matching.domain.*
import posttrade.matching.engine.*

import scala.util.Random

class MatchingPropertiesSuite extends ScalaCheckSuite:

  private val tolerances = ToleranceConfig()

  private val genEconomics: Gen[TradeEconomics] =
    for
      side  <- Gen.oneOf(Side.Buy, Side.Sell)
      qty   <- Gen.choose(1, 1000000).map(BigDecimal(_))
      cents <- Gen.choose(100, 100000)
      comm  <- Gen.choose(0, 50000).map(c => BigDecimal(c) / 100)
    yield economics(side = side, quantity = qty, price = BigDecimal(cents) / 100, commission = comm)

  private def runAll(records: List[TradeRecord]): List[MatchResult] =
    val (book, released) = records.foldLeft((MatchBook.empty(tolerances), List.empty[MatchResult])) {
      case ((b, acc), r) =>
        val (next, out) = b.submit(r)
        (next, acc ++ out)
    }
    released ++ book.cutoff._2

  property("a trade always matches its own mirror image") {
    Prop.forAll(genEconomics) { e =>
      runAll(List(internal("I", e), broker("B", e))).map(_.status) == List(MatchStatus.Matched)
    }
  }

  property("pairing of records is independent of arrival order") {
    Prop.forAll(Gen.listOfN(20, genEconomics), Gen.long) { (trades, seed) =>
      // distinct quantities keep every pair unambiguous
      val unique = trades.zipWithIndex.map { case (e, i) => e.copy(quantity = e.quantity + i * 10000000) }
        .map(e => e.copy(grossAmount = e.quantity * e.price))
      val records = unique.zipWithIndex.flatMap { case (e, i) =>
        List(internal(s"I$i", e), broker(s"B$i", e))
      }
      val shuffled = new Random(seed).shuffle(records)

      def pairs(rs: List[MatchResult]): Set[(List[String], List[String])] =
        rs.map(r => (r.internalRefs, r.brokerRefs)).toSet

      val inOrder = runAll(records)
      val random  = runAll(shuffled)
      pairs(inOrder) == pairs(random) && random.forall(_.status == MatchStatus.Matched)
    }
  }

  property("every submitted record is accounted for exactly once after cut-off") {
    Prop.forAll(Gen.listOfN(15, genEconomics), Gen.listOfN(15, genEconomics)) { (ours, theirs) =>
      val records = ours.zipWithIndex.map((e, i) => internal(s"I$i", e)) ++
        theirs.zipWithIndex.map((e, i) => broker(s"B$i", e))
      val results = runAll(records)
      val seenInternal = results.flatMap(_.internalRefs)
      val seenBroker   = results.flatMap(_.brokerRefs)
      seenInternal.sorted == ours.indices.map(i => s"I$i").sorted &&
      seenBroker.sorted == theirs.indices.map(i => s"B$i").sorted
    }
  }
