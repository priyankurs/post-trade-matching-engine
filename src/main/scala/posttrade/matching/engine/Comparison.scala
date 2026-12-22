package posttrade.matching.engine

import posttrade.matching.domain.TradeEconomics

/** Tolerances applied to the "soft" economic fields. Quantity and settlement date are compared exactly by default
  * because a quantity or value-date break almost always means a booking error, not rounding.
  *
  * @param priceToleranceBps
  *   relative price tolerance in basis points of the broker price
  * @param amountTolerance
  *   absolute tolerance, in trade currency, for gross and net amounts
  * @param commissionTolerance
  *   absolute tolerance, in trade currency, for commission
  */
final case class ToleranceConfig(
    priceToleranceBps: BigDecimal = BigDecimal("0.5"),
    amountTolerance: BigDecimal = BigDecimal("1.00"),
    commissionTolerance: BigDecimal = BigDecimal("0.50"),
    quantityTolerance: BigDecimal = BigDecimal(0)
)

enum Field:
  case Quantity, Price, GrossAmount, Commission, NetAmount, SettlementDate

/** A field where the two sides disagree. */
final case class FieldDiff(field: Field, internal: String, broker: String, withinTolerance: Boolean)

object Comparison:

  private val BpsPerUnit = BigDecimal(10000)

  /** Compares two sets of economics and returns only the fields that differ. */
  def compare(internal: TradeEconomics, broker: TradeEconomics, tol: ToleranceConfig): List[FieldDiff] =
    List(
      numeric(Field.Quantity, internal.quantity, broker.quantity, absWithin(tol.quantityTolerance)),
      numeric(Field.Price, internal.price, broker.price, bpsWithin(tol.priceToleranceBps)),
      numeric(Field.GrossAmount, internal.grossAmount, broker.grossAmount, absWithin(tol.amountTolerance)),
      numeric(Field.Commission, internal.commission, broker.commission, absWithin(tol.commissionTolerance)),
      numeric(Field.NetAmount, internal.netAmount, broker.netAmount, absWithin(tol.amountTolerance)),
      Option.when(internal.settlementDate != broker.settlementDate)(
        FieldDiff(Field.SettlementDate, internal.settlementDate.toString, broker.settlementDate.toString, false)
      )
    ).flatten

  /** Number of breaks that fall outside tolerance. Used to rank candidates. */
  def breakCount(diffs: List[FieldDiff]): Int = diffs.count(!_.withinTolerance)

  private def numeric(
      field: Field,
      internal: BigDecimal,
      broker: BigDecimal,
      within: (BigDecimal, BigDecimal) => Boolean
  ): Option[FieldDiff] =
    // compare() ignores scale, so 100.0 and 100.00 are treated as equal
    Option.when(internal.compare(broker) != 0)(
      FieldDiff(field, internal.bigDecimal.toPlainString, broker.bigDecimal.toPlainString, within(internal, broker))
    )

  private def absWithin(tolerance: BigDecimal)(a: BigDecimal, b: BigDecimal): Boolean =
    (a - b).abs <= tolerance

  private def bpsWithin(toleranceBps: BigDecimal)(a: BigDecimal, b: BigDecimal): Boolean =
    if b == 0 then a == 0
    else ((a - b).abs / b.abs) * BpsPerUnit <= toleranceBps
