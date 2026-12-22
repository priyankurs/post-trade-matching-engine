package posttrade.matching.domain

/** ISO 6166 International Securities Identification Number. Validated including the Luhn check digit. */
opaque type Isin = String

object Isin:
  private val Pattern = "^[A-Z]{2}[A-Z0-9]{9}[0-9]$".r

  def from(raw: String): Either[String, Isin] =
    val s = raw.trim.toUpperCase
    if !Pattern.matches(s) then Left(s"ISIN '$raw' is not 12 alphanumeric characters")
    else if !checkDigitValid(s) then Left(s"ISIN '$raw' has an invalid check digit")
    else Right(s)

  def unsafe(raw: String): Isin =
    from(raw).fold(err => throw new IllegalArgumentException(err), identity)

  /** Letters expand to two digits (A=10 .. Z=35), then the Luhn algorithm runs over the digit string. */
  private[domain] def checkDigitValid(s: String): Boolean =
    val digits = s.init.flatMap(c => if c.isDigit then c.toString else (c - 'A' + 10).toString)
    luhnCheckDigit(digits) == s.last.asDigit

  private[domain] def luhnCheckDigit(digits: String): Int =
    val sum = digits.reverse.zipWithIndex.map { case (ch, i) =>
      val d = ch.asDigit
      if i % 2 == 0 then
        val doubled = d * 2
        if doubled > 9 then doubled - 9 else doubled
      else d
    }.sum
    (10 - sum % 10) % 10

  extension (i: Isin) def value: String = i

/** ISO 4217 currency code. */
opaque type Currency = String

object Currency:
  private val Pattern = "^[A-Z]{3}$".r

  def from(raw: String): Either[String, Currency] =
    val s = raw.trim.toUpperCase
    if Pattern.matches(s) then Right(s) else Left(s"Currency '$raw' is not an ISO 4217 code")

  def unsafe(raw: String): Currency =
    from(raw).fold(err => throw new IllegalArgumentException(err), identity)

  extension (c: Currency) def code: String = c

/** Executing broker / counterparty identifier, e.g. a BIC or an internal party code. */
opaque type CounterpartyId = String

object CounterpartyId:
  def apply(raw: String): CounterpartyId = raw.trim.toUpperCase
  extension (c: CounterpartyId) def value: String = c
