package posttrade.matching.engine

import cats.data.NonEmptyList
import posttrade.matching.domain.*

enum MatchStatus:
  /** Every compared field is identical. */
  case Matched

  /** Some fields differ but all differences are inside tolerance. */
  case MatchedWithinTolerance

  /** Best available candidate still has at least one out-of-tolerance break. Raised at cut-off. */
  case Mismatched

  /** Our trade has no confirmation from the counterparty by cut-off. */
  case Unmatched

  /** The counterparty confirmed a trade we cannot find on our books ("alleged" trade). */
  case Alleged

final case class MatchResult(
    status: MatchStatus,
    key: MatchKey,
    internalRefs: List[String],
    brokerRefs: List[String],
    diffs: List[FieldDiff]
):
  def isPositive: Boolean = status == MatchStatus.Matched || status == MatchStatus.MatchedWithinTolerance

object MatchResult:
  def fromDiffs(key: MatchKey, internal: List[TradeRecord], broker: List[TradeRecord], diffs: List[FieldDiff]): MatchResult =
    val status =
      if diffs.isEmpty then MatchStatus.Matched
      else if diffs.forall(_.withinTolerance) then MatchStatus.MatchedWithinTolerance
      else MatchStatus.Mismatched
    MatchResult(status, key, internal.map(_.ref), broker.map(_.ref), diffs)

/** Immutable order-book-style state for continuous matching.
  *
  * Records arrive from either side in any order. Each arrival triggers a match attempt within its [[MatchKey]] bucket:
  *
  *   1. one-to-one: the broker confirmation against each open internal record, picking the best candidate;
  *   1. one-to-many: if no 1:1 match, the broker confirmation against the aggregate of all open internal records in the
  *      bucket (a block-level confirm covering several fills or allocations).
  *
  * Only positive matches are released immediately. A record whose best candidate has hard breaks stays open, because
  * a better counterpart may still arrive. At [[cutoff]] every remaining record is resolved into Mismatched, Unmatched
  * or Alleged.
  */
final case class MatchBook(
    openInternal: Map[MatchKey, Vector[TradeRecord]],
    openBroker: Map[MatchKey, Vector[TradeRecord]],
    tolerances: ToleranceConfig
):

  def openCount: Int = openInternal.values.map(_.size).sum + openBroker.values.map(_.size).sum

  /** Adds a record and returns the new book plus any matches released by it. */
  def submit(record: TradeRecord): (MatchBook, List[MatchResult]) =
    val withRecord = record.source match
      case Source.Internal => copy(openInternal = append(openInternal, record))
      case Source.Broker   => copy(openBroker = append(openBroker, record))
    withRecord.resolve(record.key)

  /** Ends the matching window. Every open record is resolved and the book is emptied. */
  def cutoff: (MatchBook, List[MatchResult]) =
    val keys = (openInternal.keySet ++ openBroker.keySet).toList
    val results = keys.flatMap { key =>
      closeBucket(key, openInternal.getOrElse(key, Vector.empty), openBroker.getOrElse(key, Vector.empty))
    }
    (copy(openInternal = Map.empty, openBroker = Map.empty), results)

  // ---------------------------------------------------------------------------------------------------------------

  private def resolve(key: MatchKey): (MatchBook, List[MatchResult]) =
    val (internalLeft, brokerLeft, results) =
      openBroker.getOrElse(key, Vector.empty).foldLeft((openInternal.getOrElse(key, Vector.empty), Vector.empty[TradeRecord], List.empty[MatchResult])) {
        case ((internals, unmatchedBrokers, acc), broker) =>
          tryMatch(key, broker, internals) match
            case Some((result, consumed)) =>
              (internals.filterNot(r => consumed.contains(r.ref)), unmatchedBrokers, result :: acc)
            case None =>
              (internals, unmatchedBrokers :+ broker, acc)
      }
    val book = copy(
      openInternal = update(openInternal, key, internalLeft),
      openBroker = update(openBroker, key, brokerLeft)
    )
    (book, results.reverse)

  /** Returns a positive match for `broker` together with the refs of the internal records it consumed. */
  private def tryMatch(key: MatchKey, broker: TradeRecord, internals: Vector[TradeRecord]): Option[(MatchResult, Set[String])] =
    val oneToOne = bestCandidate(key, broker, internals).filter(_.isPositive)
    oneToOne.map(r => (r, r.internalRefs.toSet)).orElse {
      if internals.size < 2 then None
      else
        val nel = NonEmptyList.fromListUnsafe(internals.toList)
        TradeEconomics.aggregate(nel.map(_.economics)).toOption.flatMap { block =>
          val diffs  = Comparison.compare(block, broker.economics, tolerances)
          val result = MatchResult.fromDiffs(key, internals.toList, List(broker), diffs)
          Option.when(result.isPositive)((result, internals.map(_.ref).toSet))
        }
    }

  private def bestCandidate(key: MatchKey, broker: TradeRecord, internals: Vector[TradeRecord]): Option[MatchResult] =
    internals
      .map { internal =>
        val diffs = Comparison.compare(internal.economics, broker.economics, tolerances)
        MatchResult.fromDiffs(key, List(internal), List(broker), diffs)
      }
      .minByOption(r => (Comparison.breakCount(r.diffs), r.diffs.size))

  private def closeBucket(key: MatchKey, internals: Vector[TradeRecord], brokers: Vector[TradeRecord]): List[MatchResult] =
    val (remainingInternals, paired) = brokers.foldLeft((internals, List.empty[MatchResult])) {
      case ((open, acc), broker) =>
        bestCandidate(key, broker, open) match
          case Some(result) =>
            (open.filterNot(r => result.internalRefs.contains(r.ref)), result :: acc)
          case None =>
            (open, MatchResult(MatchStatus.Alleged, key, Nil, List(broker.ref), Nil) :: acc)
    }
    val unmatched = remainingInternals.toList.map(r => MatchResult(MatchStatus.Unmatched, key, List(r.ref), Nil, Nil))
    paired.reverse ++ unmatched

  private def append(m: Map[MatchKey, Vector[TradeRecord]], r: TradeRecord): Map[MatchKey, Vector[TradeRecord]] =
    m.updated(r.key, m.getOrElse(r.key, Vector.empty) :+ r)

  private def update(
      m: Map[MatchKey, Vector[TradeRecord]],
      key: MatchKey,
      records: Vector[TradeRecord]
  ): Map[MatchKey, Vector[TradeRecord]] =
    if records.isEmpty then m.removed(key) else m.updated(key, records)

object MatchBook:
  def empty(tolerances: ToleranceConfig): MatchBook = MatchBook(Map.empty, Map.empty, tolerances)
