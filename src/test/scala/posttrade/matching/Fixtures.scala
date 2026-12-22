package posttrade.matching

import posttrade.matching.domain.*

import java.time.LocalDate

object Fixtures:

  val Apple: Isin     = Isin.unsafe("US0378331005")
  val Microsoft: Isin = Isin.unsafe("US5949181045")
  val Sap: Isin       = Isin.unsafe("DE0007164600")

  val Usd: Currency = Currency.unsafe("USD")
  val BrokerA       = CounterpartyId("BRKAUS33")

  val TradeDate: LocalDate  = LocalDate.of(2026, 12, 15)
  val SettleDate: LocalDate = LocalDate.of(2026, 12, 16)

  def economics(
      isin: Isin = Apple,
      side: Side = Side.Buy,
      quantity: BigDecimal = 1000,
      price: BigDecimal = BigDecimal("189.25"),
      commission: BigDecimal = BigDecimal("94.63"),
      settlementDate: LocalDate = SettleDate
  ): TradeEconomics =
    val gross = quantity * price
    val net   = if side == Side.Buy then gross + commission else gross - commission
    TradeEconomics(isin, side, quantity, price, Usd, TradeDate, settlementDate, gross, commission, net)

  def internal(ref: String, e: TradeEconomics, cpty: CounterpartyId = BrokerA): TradeRecord =
    TradeRecord(ref, Source.Internal, cpty, Some("FUND-A"), e)

  def broker(ref: String, e: TradeEconomics, cpty: CounterpartyId = BrokerA): TradeRecord =
    TradeRecord(ref, Source.Broker, cpty, None, e)
