package posttrade.matching.io

import cats.syntax.all.*
import posttrade.matching.domain.*
import posttrade.matching.engine.{MatchResult, MatchStatus}

import java.time.LocalDate
import scala.util.Try

/** Minimal CSV codec for trade records and match reports. Deliberately dependency-free; fields must not contain commas.
  *
  * Input columns:
  * {{{
  * ref,counterparty,account,isin,side,quantity,price,currency,trade_date,settle_date,gross,commission,net
  * }}}
  */
object Csv:

  val TradeHeader: String =
    "ref,counterparty,account,isin,side,quantity,price,currency,trade_date,settle_date,gross,commission,net"

  final case class ParseError(line: Int, message: String)

  def parseTrade(source: Source, lineNo: Int, line: String): Either[ParseError, TradeRecord] =
    val cols = line.split(",", -1).map(_.trim)
    if cols.length != 13 then Left(ParseError(lineNo, s"expected 13 columns, found ${cols.length}"))
    else
      val parsed: Either[String, TradeRecord] = for
        isin       <- Isin.from(cols(3))
        side       <- Side.parse(cols(4))
        qty        <- decimal("quantity", cols(5))
        price      <- decimal("price", cols(6))
        ccy        <- Currency.from(cols(7))
        tradeDate  <- date("trade_date", cols(8))
        settleDate <- date("settle_date", cols(9))
        gross      <- decimal("gross", cols(10))
        commission <- decimal("commission", cols(11))
        net        <- decimal("net", cols(12))
        _          <- Either.cond(qty > 0, (), "quantity must be positive")
        _          <- Either.cond(!settleDate.isBefore(tradeDate), (), "settle_date is before trade_date")
      yield TradeRecord(
        ref = cols(0),
        source = source,
        counterparty = CounterpartyId(cols(1)),
        account = Option(cols(2)).filter(_.nonEmpty),
        economics = TradeEconomics(isin, side, qty, price, ccy, tradeDate, settleDate, gross, commission, net)
      )
      parsed.leftMap(msg => ParseError(lineNo, msg))

  val ReportHeader: String = "status,isin,side,counterparty,trade_date,internal_refs,broker_refs,breaks"

  def reportLine(r: MatchResult): String =
    val breaks = r.diffs
      .map { d =>
        val flag = if d.withinTolerance then "~" else "!"
        s"$flag${d.field}(${d.internal} vs ${d.broker})"
      }
      .mkString(" ")
    List(
      r.status.toString,
      r.key.isin.value,
      r.key.side.toString,
      r.key.counterparty.value,
      r.key.tradeDate.toString,
      r.internalRefs.mkString("|"),
      r.brokerRefs.mkString("|"),
      breaks
    ).mkString(",")

  def summary(results: List[MatchResult]): String =
    val counts = results.groupBy(_.status).view.mapValues(_.size).toMap
    val total  = results.size
    val lines = MatchStatus.values.toList.map { s =>
      val n   = counts.getOrElse(s, 0)
      val pct = if total == 0 then 0.0 else n * 100.0 / total
      f"  ${s.toString}%-24s $n%5d  ($pct%5.1f%%)"
    }
    (s"Match summary ($total results)" :: lines).mkString("\n")

  private def decimal(name: String, raw: String): Either[String, BigDecimal] =
    Try(BigDecimal(raw)).toEither.leftMap(_ => s"$name '$raw' is not a number")

  private def date(name: String, raw: String): Either[String, LocalDate] =
    Try(LocalDate.parse(raw)).toEither.leftMap(_ => s"$name '$raw' is not an ISO date (yyyy-MM-dd)")
