package posttrade.matching

import munit.FunSuite
import posttrade.matching.Fixtures.*
import posttrade.matching.domain.*
import posttrade.matching.engine.*

import java.time.LocalDate

class MatchBookSuite extends FunSuite:

  private val tolerances = ToleranceConfig()

  private def run(records: TradeRecord*): List[MatchResult] =
    val (book, released) = records.foldLeft((MatchBook.empty(tolerances), List.empty[MatchResult])) {
      case ((b, acc), r) =>
        val (next, out) = b.submit(r)
        (next, acc ++ out)
    }
    released ++ book.cutoff._2

  test("identical economics match exactly") {
    val e = economics()
    val results = run(internal("I1", e), broker("B1", e))
    assertEquals(results.map(_.status), List(MatchStatus.Matched))
  }

  test("match is released as soon as the second side arrives, regardless of order") {
    val e = economics()
    val (book1, out1) = MatchBook.empty(tolerances).submit(broker("B1", e))
    assert(out1.isEmpty)
    val (book2, out2) = book1.submit(internal("I1", e))
    assertEquals(out2.map(_.status), List(MatchStatus.Matched))
    assertEquals(book2.openCount, 0)
  }

  test("commission difference inside tolerance is MatchedWithinTolerance") {
    val ours   = economics(commission = BigDecimal("94.63"))
    val theirs = economics(commission = BigDecimal("94.80"))
    val result = run(internal("I1", ours), broker("B1", theirs)).head
    assertEquals(result.status, MatchStatus.MatchedWithinTolerance)
    assert(result.diffs.map(_.field).contains(Field.Commission))
    assert(result.diffs.forall(_.withinTolerance))
  }

  test("price break outside tolerance stays open and is reported as Mismatched at cut-off") {
    val ours   = economics(price = BigDecimal("189.25"))
    val theirs = economics(price = BigDecimal("189.75"))
    val (book, released) = MatchBook.empty(tolerances).submit(internal("I1", ours))._1.submit(broker("B1", theirs))
    assert(released.isEmpty, "a hard break must not be released before cut-off")
    val atCutoff = book.cutoff._2
    assertEquals(atCutoff.map(_.status), List(MatchStatus.Mismatched))
    assert(atCutoff.head.diffs.exists(d => d.field == Field.Price && !d.withinTolerance))
  }

  test("settlement date break is never tolerated") {
    val theirs = economics(settlementDate = LocalDate.of(2026, 12, 17))
    val result = run(internal("I1", economics()), broker("B1", theirs)).head
    assertEquals(result.status, MatchStatus.Mismatched)
    assertEquals(result.diffs.map(_.field), List(Field.SettlementDate))
  }

  test("block confirmation matches the aggregate of several fills (1:many)") {
    val fill1 = economics(isin = Sap, quantity = 600, price = BigDecimal("132.40"), commission = BigDecimal("39.72"))
    val fill2 = economics(isin = Sap, quantity = 400, price = BigDecimal("132.55"), commission = BigDecimal("26.51"))
    val block = economics(isin = Sap, quantity = 1000, price = BigDecimal("132.46"), commission = BigDecimal("66.23"))

    val results = run(broker("B1", block), internal("I1", fill1), internal("I2", fill2))
    assertEquals(results.size, 1)
    assertEquals(results.head.status, MatchStatus.Matched)
    assertEquals(results.head.internalRefs.toSet, Set("I1", "I2"))
  }

  test("trades with no counterpart become Unmatched (ours) and Alleged (theirs)") {
    val results = run(
      internal("I1", economics(isin = Apple)),
      broker("B1", economics(isin = Microsoft))
    )
    assertEquals(results.map(_.status).toSet, Set(MatchStatus.Unmatched, MatchStatus.Alleged))
  }

  test("records for a different counterparty are never candidates") {
    val e       = economics()
    val results = run(internal("I1", e), broker("B1", e, CounterpartyId("OTHERGB2L")))
    assertEquals(results.map(_.status).toSet, Set(MatchStatus.Unmatched, MatchStatus.Alleged))
  }

  test("picks the best candidate when several internal trades share a key") {
    val exact = economics(commission = BigDecimal("94.63"))
    val off   = economics(price = BigDecimal("190.00"))
    val results = run(internal("I-off", off), internal("I-exact", exact), broker("B1", exact))
    val matched = results.find(_.status == MatchStatus.Matched).get
    assertEquals(matched.internalRefs, List("I-exact"))
    assert(results.exists(r => r.status == MatchStatus.Unmatched && r.internalRefs == List("I-off")))
  }
