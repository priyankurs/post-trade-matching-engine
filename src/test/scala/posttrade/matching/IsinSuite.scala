package posttrade.matching

import munit.FunSuite
import posttrade.matching.domain.Isin

class IsinSuite extends FunSuite:

  test("accepts real ISINs with valid check digits") {
    List("US0378331005", "US5949181045", "GB0002634946", "DE0007164600", "US88160R1014", "GB00B03MLX29")
      .foreach(s => assert(Isin.from(s).isRight, s))
  }

  test("rejects a wrong check digit") {
    assert(Isin.from("US0378331006").isLeft)
  }

  test("rejects malformed input") {
    assert(Isin.from("US03783310").isLeft)
    assert(Isin.from("1S0378331005").isLeft)
  }

  test("normalises case and whitespace") {
    assertEquals(Isin.from(" us0378331005 ").map(_.value), Right("US0378331005"))
  }
