package posttrade.matching.domain

import cats.data.NonEmptyList

import java.time.LocalDate
import scala.math.BigDecimal.RoundingMode

enum Side:
  case Buy, Sell

object Side:
  def parse(raw: String): Either[String, Side] = raw.trim.toUpperCase match
    case "B" | "BUY" | "1"  => Right(Side.Buy)
    case "S" | "SELL" | "2" => Right(Side.Sell)
    case other              => Left(s"Unknown side '$other'")

/** Where a record came from. Internal = our OMS / booking system, Broker = the counterparty's confirmation (e.g. via
  * CTM, ICE Link or an MT518/FIX AK feed).
  */
enum Source:
  case Internal, Broker

/** The economic fields that both sides of a trade must agree on.
  *
  * Both sides are expressed from the investment manager's point of view (as on a CTM-style platform), so a buy on our
  * books should be a buy on the broker's confirmation.
  */
final case class TradeEconomics(
    isin: Isin,
    side: Side,
    quantity: BigDecimal,
    price: BigDecimal,
    currency: Currency,
    tradeDate: LocalDate,
    settlementDate: LocalDate,
    grossAmount: BigDecimal,
    commission: BigDecimal,
    netAmount: BigDecimal
)

object TradeEconomics:

  /** Price scale used when averaging prices across fills. */
  val AvgPriceScale = 8

  /** Collapses several fills / allocations into one block so they can be compared against a single block-level
    * confirmation. Price becomes the quantity-weighted average price; amounts are summed.
    */
  def aggregate(parts: NonEmptyList[TradeEconomics]): Either[String, TradeEconomics] =
    val head = parts.head
    val inconsistent = parts.tail.filterNot { p =>
      p.isin == head.isin && p.side == head.side && p.currency == head.currency &&
      p.tradeDate == head.tradeDate && p.settlementDate == head.settlementDate
    }
    if inconsistent.nonEmpty then
      Left("Cannot aggregate fills with different ISIN, side, currency, trade date or settlement date")
    else
      val qty = parts.sumOf(_.quantity)
      if qty == 0 then Left("Cannot aggregate fills with zero total quantity")
      else
        val consideration = parts.sumOf(p => p.quantity * p.price)
        Right(
          head.copy(
            quantity = qty,
            price = (consideration / qty).setScale(AvgPriceScale, RoundingMode.HALF_UP),
            grossAmount = parts.sumOf(_.grossAmount),
            commission = parts.sumOf(_.commission),
            netAmount = parts.sumOf(_.netAmount)
          )
        )

  // Small helper so the domain does not need a cats Monoid for BigDecimal in scope.
  extension (nel: NonEmptyList[TradeEconomics])
    private def sumOf(f: TradeEconomics => BigDecimal): BigDecimal =
      nel.toList.map(f).sum

/** A single trade record from either side of the match. */
final case class TradeRecord(
    ref: String,
    source: Source,
    counterparty: CounterpartyId,
    account: Option[String],
    economics: TradeEconomics
):
  def key: MatchKey = MatchKey(
    economics.isin,
    economics.side,
    counterparty,
    economics.tradeDate,
    economics.currency
  )

/** The "hard" fields that must be identical before two records are even considered candidates for one another. Every
  * other field is compared with tolerances.
  */
final case class MatchKey(
    isin: Isin,
    side: Side,
    counterparty: CounterpartyId,
    tradeDate: LocalDate,
    currency: Currency
)
