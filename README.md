# Post-Trade Matching Engine

[![CI](https://github.com/priyankurs/post-trade-matching-engine/actions/workflows/ci.yml/badge.svg)](https://github.com/priyankurs/post-trade-matching-engine/actions/workflows/ci.yml)

A tolerance-based trade matching engine for the **post-trade confirmation** stage, written in Scala 3 with
Cats Effect and FS2.

It does the job that platforms like DTCC CTM, ICE Link or an in-house affirmation service do between execution and
settlement: compare the trades on **our books** (OMS / booking system) with the **broker's confirmations**, release
the clean matches straight through, and put the breaks in front of operations before the affirmation cut-off.

## What it demonstrates

| Area | How |
|---|---|
| Post-trade domain modelling | ISIN (with Luhn check digit), side, trade / settlement date, gross, commission, net. `MatchKey` vs tolerance fields mirrors how real matching platforms split hard and soft fields |
| Matching outcomes | `Matched`, `MatchedWithinTolerance`, `Mismatched`, `Unmatched` (ours only), `Alleged` (theirs only) |
| Block vs allocation matching | A single block confirmation is matched against the **aggregate** of several fills (quantity-weighted average price, summed amounts) |
| Candidate ranking | When several records share a key, the candidate with the fewest out-of-tolerance breaks wins |
| Continuous matching | Records arrive in any order. Positive matches are released as soon as the second side arrives. Hard breaks are held until cut-off, because a better counterpart may still turn up |
| Functional core, imperative shell | `MatchBook` is a pure, immutable state machine. `MatchingEngine` wraps it in a `Ref` so it's safe for concurrent feeds |
| Streaming | FS2 pipeline that merges two feeds concurrently and writes a CSV break report |
| Testing | munit, plus ScalaCheck properties: a mirror always matches, results don't depend on arrival order, and every record is reported exactly once |

## How matching works

```mermaid
flowchart LR
    OMS[Internal trades<br/>OMS extract] --> M{{merge}}
    BRK[Broker confirms<br/>CTM / ICE Link / FIX AK] --> M
    M --> E[MatchingEngine<br/>Ref of MatchBook]
    E -->|positive match| R[Match report]
    E -->|cut-off| C[Resolve open records]
    C -->|best candidate has breaks| MM[Mismatched]
    C -->|ours only| U[Unmatched]
    C -->|theirs only| A[Alleged]
    MM --> R
    U --> R
    A --> R
```

1. **Bucketing.** Every record is placed in a bucket by its `MatchKey`: ISIN, side, counterparty, trade date and
   currency. Records in different buckets are never compared.
2. **One-to-one.** When something arrives, every open broker confirm in that bucket is compared field by field with
   each open internal record. The best candidate is picked by `(out-of-tolerance breaks, total diffs)`.
3. **One-to-many.** If there's no positive 1:1 match and two or more internal records are open, the confirm is
   compared with their aggregate. That covers a broker confirming a block that was booked as several fills.
4. **Tolerances** (`ToleranceConfig`):

   | Field | Default rule |
   |---|---|
   | Quantity | exact |
   | Settlement date | exact (a value-date break is never tolerated) |
   | Price | ±0.5 bp of the broker price |
   | Gross / net amount | ±1.00 in trade currency |
   | Commission | ±0.50 in trade currency |

5. **Cut-off.** Remaining records are resolved. A confirm with a candidate becomes `Mismatched`, with field-level
   breaks attached. A confirm without one becomes `Alleged`. Leftover internal trades become `Unmatched`.

## Running it

Requires JDK 17+ and sbt.

```bash
sbt test
sbt "run sample-data/internal-trades.csv sample-data/broker-confirms.csv target/match-report.csv"
```

The sample data covers one of every outcome (the `SampleDataSuite` test checks this):

| Scenario | Result |
|---|---|
| AAPL buy, identical on both sides | `Matched` |
| MSFT sell, commission 103.03 vs 103.20 | `MatchedWithinTolerance` |
| SAP: two fills (600 @ 132.40, 400 @ 132.55) vs one block (1000 @ 132.46) | `Matched` (1:many) |
| BAE price 12.845 vs 12.875 (≈23 bp) | `Mismatched` |
| BNP settlement date 17 Dec vs 18 Dec | `Mismatched` |
| Shell sell with no confirmation | `Unmatched` |
| AMZN confirm not on our books | `Alleged` |
| Bad ISIN check digit | rejected at parse time and logged with its line number |

In the report, breaks are flagged `~` (inside tolerance) or `!` (hard break), for example
`!Price(12.845 vs 12.875) !GrossAmount(64225.00 vs 64375.00) ~Commission(32.11 vs 32.19) !NetAmount(64257.11 vs 64407.19)`.

## Project layout

```
src/main/scala/posttrade/matching/
  domain/       Isin, Currency, CounterpartyId (opaque types), TradeEconomics, TradeRecord, MatchKey
  engine/       Comparison (tolerances), MatchBook (pure state machine), MatchingEngine (Ref + FS2 pipe)
  io/           CSV codec, report and summary
  Main.scala    Batch runner
src/test/scala/ Unit tests, ScalaCheck properties, concurrency test, end-to-end test on sample data
```

## Possible extensions

- Kafka source and sink (fs2-kafka) in place of the CSV files, with the book snapshotted to a compacted topic
- Per-counterparty and per-asset-class tolerance profiles
- Allocation-level matching (block confirm → allocation confirms) and MT515 / MT518 parsing
- Persisting the open book (doobie / Postgres) so it survives a restart
