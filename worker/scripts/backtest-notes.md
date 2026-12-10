## Reading these numbers

- **The dead set is partly easy.** A token whose price collapses usually drains its pool, so most dead
  tokens are `DANGER` because their main pool holds under $10k. That is a true statement about the
  token, but it overlaps with what the label measures. The informative cases are the dead tokens whose
  pool still held at least $10k when labelled (the "deepest first" picks): UBF `RZJskm…` (≈ $750k pool,
  FDV ≈ $130M, price −97% from its peak) is only `CAUTION`, on FDV/liquidity and few distinct buyers in
  fast mode and large sells in full mode; P=NIS is `CAUTION` on modest liquidity; Rockstar, JOB and
  CBUCKS are `DANGER` on holder concentration or a collapsed holder count. The engine has no
  "price fell 90% from its peak" signal, on purpose for now: it would need pool OHLCV on every verdict.
- **Rugs older than a day lose their best signal.** `liquidity_removed` only looks at the last 24 hours
  of `liquidity_events`, so the two rugs pulled on 2026-12-08 are `DANGER` for a pool with $0 left, not
  for the withdrawal itself. `liquidity_events` exists only for PumpSwap and Meteora DAMM v2 pools.
- **No healthy-but-young control group.** The set has established tokens and failed ones, nothing in
  between, so it does not measure how often a fresh legitimate launch is called `CAUTION`/`DANGER`, or
  how often a fresh token that later fails is called `NO_RED_FLAGS`. The live `/discover` list showed
  why this matters: an 11-hour-old pump.fun token up 2,788% in 24 h was `NO_RED_FLAGS` with the young
  pool as its only warning. Since then (contract v1.1) a token that is not established and whose main
  pool is younger than 24 hours is at least `CAUTION`, and a 24 h rise of 300% or more on such a token
  adds a `price_spike` warning. These rules come from that example, not from this labelled set.
- **Samples are not independent.** Many failed tokens reuse names (UBF, ACR, USOV, AU79) and probably
  come from a few deployers; the set keeps one token per symbol and label, which limits but does not
  remove this. Everything was labelled and graded within one day, on one market regime.

## Calibration done with this backtest

- First run (same rules, before this change): 41/42 hits at both depths. The miss was **DRIFT**,
  `DANGER` for "thin liquidity": its largest pool held $7k of the $117k it has across pools, and the
  single-pool estimate of a $1,000 sell was 37%. A real Jupiter quote for a $1,000 DRIFT sell, routed
  over four pools, returned $933 (6.7% cost). Change: for established tokens whose total reserve is at
  least twice the main pool's, `liquidity` is graded on the total and the single-pool `exit_cost` is
  capped at `warn`. DRIFT is now `NO_RED_FLAGS` with an exit-cost warning, which matches the quote.
  Unlisted tokens keep the main-pool view (their totals can include fake-reserve pools).
- No threshold in `T` was changed: nothing in this set argued for a specific new value, and tuning
  thresholds to 42 tokens from one day would fit noise.
- Left as is: **mSOL** flips between `NO_RED_FLAGS` and `CAUTION` from run to run (sells 2–4× buys in
  the last hour on its main pool, a large sell, a GeckoTerminal score under 40; in the final run fast
  was `NO_RED_FLAGS` and full `CAUTION`). It counts as a hit, but for a liquid-staking token it is a
  weak alarm. `sell_pressure` stays uncapped for every token because it is also how a dump looks.
