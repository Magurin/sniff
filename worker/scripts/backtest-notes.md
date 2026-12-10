## Reading these numbers (contract v1.2 engine)

- **The dead set is now easy, partly by construction.** A token is labelled *dead* when its last hourly
  close is at least 90% below its peak, and v1.2 adds `price_crash` (24 h / 6 h fall) and, at full
  depth, `drawdown` (fall from the 7-day peak). Those signals measure nearly what the label measures,
  so the dead row says little about them; it does show they fire. `drawdown` is danger on 23 of the
  25 dead/rugged tokens and `price_crash` on 19 (the count line at the top is computed from the results
  table). The informative cases are the dead tokens whose pool
  still held real money: **UBF `RZJskm…`** (≈ $750k pool, −97% in 6 hours) was `CAUTION` under v1.1
  and is now `DANGER` at both depths; **P\*\*S** is `CAUTION` at fast (modest liquidity, exit cost) and
  `DANGER` at full only through `drawdown` (−93% from its 7-day peak). Only these two owe their
  `DANGER` to v1.2 signals alone; the other 23 already had a v1.1 danger (thin or drained pool,
  concentration, liquidity removal) as well.
- **Young-healthy control group.** Nine 3–14-day-old tokens that were still trading both ways near
  their peak. Full depth: 2 `NO_RED_FLAGS`, 6 `CAUTION`, 1 `DANGER`; fast: 4, 4, 1. The v1.1 engine,
  run on the same recorded answers at fast depth, gave 3, 5, 1: the v1.2 fast signals raised no new
  warning on this group, and one token (FOLD) went from `CAUTION` to `NO_RED_FLAGS` because its pool's
  share of supply now comes out of the top-10 figure (32% → 23%). Most `CAUTION`s are modest liquidity
  ($27k–43k pools) with its exit cost: true of small pools, and v1.1 rules. At full depth the new
  `top40_share` warned on three of the nine (FUNNY 81%, BEANCAT 81%, ANSEM 92%), which is what moved
  FUNNY from `NO_RED_FLAGS` (fast) to `CAUTION` (full); FOLD's full `CAUTION` comes from two large
  sells. **ANSEM** is `DANGER` and counts as a miss: CoinGecko puts 98% of its supply in the 10 largest
  wallets, 90% after its pool. That is a real concentration (v1.1 said the same), so either the label
  is too generous or the token is riskier than its chart; we left it as a miss rather than relabel it.
- **Finding the control group was itself a result.** The first pass (unlisted, pool 3–10 days old,
  reserve and 24 h volume ≥ $50k, all DEXes) checked 41 candidates and found one organic token. The
  rest were (a) "staircase" PumpSwap pools climbing ~1% an hour with almost no down candles and 9–35
  distinct traders a day (USOV, GOTF, FODF, ABR, USOI, UOX: the same ticker families as the dead set),
  and (b) concentrated-liquidity pools held flat at 0.2–0.3% hourly volatility under borrowed names
  (MONERO, NIGHT, IOTA, KAS, NEAR, ZEC, ALGO, Ethereum, TRC20-USDT...), the pattern `fake_liquidity`
  and `impersonation` target. The method now requires two-way price movement and a PumpSwap pass with
  lower floors; we did not grade the rejected candidates, so this run does not measure how v1.2 rates
  them.
- **Established tokens.** 17 of 17 `NO_RED_FLAGS` at both depths. **ORCA** keeps one warning: CoinGecko
  reports its mint authority as active, which v1.1 excused with the stablecoin wording ("issuer-backed
  tokens such as stablecoins") and v1.2 shows as a warning explained by the team's control of supply.
  Its 48 sells per buy in an hour on a flat price are a note, not a warning: for established tokens
  heavy selling counts only while the price falls (arbitrage bots dominate trade counts). **mSOL**,
  which flipped between levels run to run, is now `NO_RED_FLAGS` at both depths: its low GeckoTerminal
  score is `info` for established tokens and its mint authority is issuer-backed (CoinGecko category
  "Liquid Staking Tokens").
- **Fast and full agree.** Both are graded on one snapshot; full was higher than fast for 3 of 51
  tokens (P\*\*S, FUNNY, FOLD: full-only signals) and is never lower by construction.
- **Samples are not independent, and it is one day.** Many failed tokens reuse names (UBF, USOV, AU79)
  and probably come from a few deployers; one token per symbol and label is kept. Everything was
  labelled and graded within two days, on one market regime. Nine young tokens is a small control.

## Calibration done with this backtest

- v1.1 (2026-12-09): **DRIFT** was `DANGER` for "thin liquidity" (its largest pool held $7k of the
  $117k it has across pools). Since then, for established tokens whose total reserve is at least twice
  the main pool's, `liquidity` is graded on the total and `exit_cost` is capped at `warn`.
- v1.2 (2026-12-10), after the first run of this set: `few_sellers` warned on two established tokens
  (POPCAT 0.34, DRIFT 0.32 sellers per buyer on one pool). Long-listed tokens trade through aggregators
  and bots, so `few_sellers` is now `info` for established tokens, like `unique_buyers`. Both are
  `NO_RED_FLAGS` again. No threshold in `T` was tuned to this set: the v1.2 thresholds come from the
  review's named examples (STRN, JOSE, MONERO, ETCHY for `few_sellers`; UBF, RUMORS for `price_crash`)
  and the 20 trending pools recorded with the fixtures, none of which `few_sellers` flags.

## Worker 0.4.1 re-run (same recorded answers)

This run replays the CoinGecko answers recorded for the v1.2 run (`BACKTEST_CACHE`) with the engine clock
fixed at that run's time, so only the engine changed. 0.4.1 counts a pool's liquidity as what sellers can
draw on (at most twice its SOL/USDC side when composition is known), picks the main pool by that figure,
grades an established token's spread liquidity without fake or stale claims, and divides FDV by real
liquidity. The old engine, run on the same answers and clock, gives the same level for all 51 tokens at
both depths. What moved: young-healthy main pools read 2–3% lower ($27k–43k instead of $28k–44k, PumpSwap
pools whose two sides are not exactly equal), **SLUSH** gets a `liquidity` warning ($49.5k, just under the
$50k line; still `NO_RED_FLAGS`), **GORF**'s pool reads $297 instead of its listed $1.4k (mostly its own
token), and BONK and JUP show $1.15M and $3.1M across their pools instead of their largest pool alone.
