package posttrade.matching.engine

import cats.effect.{Concurrent, Ref}
import cats.syntax.all.*
import fs2.{Pipe, Stream}
import posttrade.matching.domain.TradeRecord

/** Effectful, concurrency-safe wrapper around the pure [[MatchBook]].
  *
  * All state transitions go through `Ref.modify`, so records can be submitted from several streams (e.g. an OMS feed
  * and a CTM feed) at the same time without locks.
  */
trait MatchingEngine[F[_]]:
  def submit(record: TradeRecord): F[List[MatchResult]]
  def cutoff: F[List[MatchResult]]
  def openCount: F[Int]

object MatchingEngine:

  def create[F[_]: Concurrent](tolerances: ToleranceConfig): F[MatchingEngine[F]] =
    Ref.of[F, MatchBook](MatchBook.empty(tolerances)).map { ref =>
      new MatchingEngine[F]:
        def submit(record: TradeRecord): F[List[MatchResult]] = ref.modify(_.submit(record))
        def cutoff: F[List[MatchResult]]                      = ref.modify(_.cutoff)
        def openCount: F[Int]                                 = ref.get.map(_.openCount)
    }

  /** Runs a full matching window: submits every record from `records`, then applies cut-off once the input ends. */
  def window[F[_]: Concurrent](engine: MatchingEngine[F]): Pipe[F, TradeRecord, MatchResult] =
    records =>
      records.evalMap(engine.submit).flatMap(Stream.emits) ++
        Stream.eval(engine.cutoff).flatMap(Stream.emits)
