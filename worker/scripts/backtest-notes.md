## v1.4 run: 110 tokens, first set + v2 batch

- **What the v2 batch adds** (59 tokens, labelled 2026-12-10T04:43Z, graded live once at 04:45Z,
  every CoinGecko answer recorded and replayed since, about 850 calls for labelling and grading):
  17 fresh launches whose pool was 1–2.4 days old when they died (13 dead, 4 rugged; 16 PumpSwap, one
  Meteora DAMM v2), 16 young tokens (pools 3–29 days old) still trading both ways near their peak,
  16 copycats (14 from `/onchain/search/pools` for 14 famous names, plus SAVIOUR and Let's BONK named
  in the review; BonkEarn was named too but its single-word name "BonkEarn" is not a match), and 10
  more established tokens (MELANIA, PNUT, GOAT, MOODENG, GIGA, JupSOL, HNT, KMNO, W, SKR).
- **Before and after on the same recorded answers** (worker 0.4.1 engine vs this one; DANGER /
  CAUTION / NO_RED_FLAGS, fast | full):

  | label | 0.4.1 engine | v1.4 engine |
  |---|---|---|
  | established (27) | 0/0/27 \| 0/0/27 | 0/0/27 \| 0/0/27 |
  | young-healthy (25) | 5/10/10 \| 7/10/8 | 5/10/10 \| 5/12/8 |
  | copycat (16) | 8/3/5 \| 8/3/5 | 8/4/4 \| 8/4/4 |
  | dead (34) | 33/1/0 \| 34/0/0 | 33/1/0 \| 34/0/0 |
  | rugged (8) | 8/0/0 \| 8/0/0 | 8/0/0 \| 8/0/0 |

  Hits went from 100 (fast) and 98 (full) of 110 to 104 and 104. `DANGER` on established +
  young-healthy: 5/52 and 7/52 before, 5/52 and 5/52 now; on dead + rugged 41/42 and 42/42, unchanged.
  Copycats named as not the real token: 2 of 16 before (both through `impersonation`), 15 of 16 now.
  The first set's levels are unchanged at both depths (51 tokens).
- **Rule change 1: `borrowed_name` (new signal, fast, no network call).** Five copycats were silent
  `NO_RED_FLAGS`: SAVIOUR ("Bonk Level Saviour", Bonk's logo, CoinGecko-listed, 17-month-old $167k
  pool), Let's BONK, Jupiter USD, "cat wif sword" and "Kitten Wif Hat". The existing `impersonation`
  only matches a whole ticker or name against CoinGecko search, needs a full check, and is off for
  established tokens, which a listing plus a month-old pool makes any of these. The new signal
  compares name and ticker words with a built-in list of 21 famous Solana tokens and their mints
  (`worker/src/verdict/famous.ts`). Severity follows the review: `warn` when the main pool is under 30
  days old or liquidity under $50k, `info` otherwise; nothing for tokens established by their own
  standing (CoinGecko rank ≤ 1000, or a main pool older than 180 days with ≥ $1M) or issuer-backed
  ones. Result: every copycat except Jupiter USD is named. SAVIOUR, Let's BONK, "cat wif sword" and
  the tokenized Trump Media stock (DJT) get an `info` note and keep their level; Kitten Wif Hat
  ($45k pool) gets a `warn` and becomes `CAUTION` with its thin-liquidity warning; on the 10 others a
  `warn` joins a verdict that was already `CAUTION` or `DANGER`. It fired on none of the 27 established or
  25 young-healthy tokens (JupSOL, "Jupiter Staked SOL", is issuer-backed and established by its pool).
  Where both apply to the same coin (a young "BONK" or "MELANIA" ticker), `impersonation` steps aside
  so one fact is one warning, unless the X account is copied too. **Identical logos are not checked**:
  CoinGecko stores every coin's image under its own id (SAVIOUR `coins/images/67145`, Bonk `28600`),
  so URLs never match; comparing bytes would cost an image fetch per verdict (Workers Free allows 50
  subrequests per request) and breaks on any re-encode, and the image CDN was not even reachable from
  the labelling machine.
- **Rule change 2: `holders_trend` is a danger only while the price falls.** Two young-healthy tokens
  were `DANGER` at full depth on that signal alone: Quanticular lost 17% of its holders in 24 hours
  while its price rose 17%, BABOON 14% at −2%. On the 42 dead and rugged tokens the signal fired as a
  danger with falls of 44–100%, always next to other dangers, and with the price down 44–100% on all
  but four (STRN, GORF, Jesus, AMEP, which keep `liquidity`/`drawdown`/`liquidity_removed` dangers).
  Holders who sell out move the price; a count that drops while the price holds is dust and bot wallets
  churning. A fall of 10% or more is now `danger` only with the main-pool price down ≥ 20% over 24 h or
  6 h (or unknown), else `warn`. Both tokens are now `CAUTION`; no dead or rugged token changed level.
  Follow-up after this run: a price only "held" when the main pool traded in those 24 hours (≥ 20
  trades or ≥ $1k of volume); a quiet pool reports a flat 0%, which now counts as unknown and keeps the
  `danger`. It guards pools that go fully quiet after an earlier crash. Re-graded with it on the same
  recorded answers, no level and no signal in the 110-token set changed (GORF and AMEP still traded
  enough in their last 24 hours to count); Quanticular and BABOON trade actively and are unaffected.
- **Rule change 3: exit cost across pools** for established tokens whose liquidity is spread (the rule
  `market.liquidityUsd` already used): the listed pools that pay out SOL, USDC or USDT and are not fake,
  lopsided, drained or bonding curves count as parallel liquidity, `X / (ΣQ + X)`. BONK's $1,000 sell
  reads 0.77% instead of 1.76% (its three listed SOL/USDC pools hold $129k on the payout side), ORCA
  0.15% (was 0.35%), mSOL 0.25% (0.47%), W 1.64% (2.07%), KMNO 0.91% (1.11%), PYTH 0.59% (0.74%).
  Pools CoinGecko does not list are left out on purpose: counting the rest of DRIFT's $117k at half
  its reserve read its $1,000 sell at 1.6%, while Jupiter charged 6.7%; listed pools read 14.3% (was
  15.8%), still an overestimate, and stay capped at `warn`. No level changed.
- **Remaining misses (6).** Five young-healthy tokens are `DANGER` on facts the label does not
  contradict, and one copycat is silent by design:
  ANSEM (first set; 10 wallets outside pools hold 90%), **nSAI** (82% outside pools; 703 buys from 47
  wallets), **NNBT** (10 wallets hold 99%; FDV 239× its liquidity), **LENDR** (creator wallet holds
  20.2%, over the 20% line), **CYCT** (FDV $123M on $17.5k of real liquidity, 7,033×; 2,361 buys from
  150 wallets) and **Jupiter USD** (labelled copycat by the name rule, but it is Jupiter's own
  issuer-backed stablecoin, which the signal deliberately leaves alone). "Healthy" in the labels means
  "still trading both ways near its peak", not "fairly distributed": concentration, a large creator
  stake and an FDV thousands of times the pool are what lets one wallet end a token, so we did not
  loosen those thresholds on four tokens.
- **The fresh dead set is easy by construction.** All 17 fresh failures are `DANGER` at both depths:
  a 1–2-day-old pump token that is 99% down holds about $1k, so `liquidity`, `price_crash` and
  `drawdown` all fire. That shows the engine names a dead launch as dead, not that it saw it coming;
  measuring early warning would need each token graded at launch, with answers recorded then.
- **Copycat levels.** 8 `DANGER` (fake $210M–213M reserves under the USDC and POPCAT names, three
  bonding curves with $1.4k, a drained "BONK", two thin old pools), 4 `CAUTION` (DJT through its live
  mint and freeze authority), 4 `NO_RED_FLAGS`: SAVIOUR, Let's BONK and "cat wif sword" with an `info`
  note, and Jupiter USD. The copycat label is the
  signal's own name rule, so this group shows what a buyer is told, not whether the rule is right; the
  established and young groups are where its false positives would show, and it had none there.

## Reading the first set (contract v1.2 engine)

- **The dead set is now easy, partly by construction.** A token is labelled *dead* when its last hourly
  close is at least 90% below its peak, and v1.2 adds `price_crash` (24 h / 6 h fall) and, at full
  depth, `drawdown` (fall from the 7-day peak). Those signals measure nearly what the label measures,
  so the dead row says little about them; it does show they fire. `drawdown` is danger on 23 of the
  25 dead/rugged tokens of the first set and `price_crash` on 19 (the count line at the top now covers
  both batches). The informative cases are the dead tokens whose pool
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
- **Fast and full agree.** Both are graded on one snapshot; full was higher than fast for 3 of 110
  tokens (P\*\*S, FUNNY, FOLD: full-only signals) and is never lower by construction.
- **Samples are not independent, and it is one day.** Many failed tokens reuse names (UBF, USOV, AU79)
  and probably come from a few deployers; one token per symbol and label is kept. Everything was
  labelled and graded within two days, on one market regime. 25 young tokens is a small control.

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
- v1.4 (2026-12-10), after grading the v2 batch: `borrowed_name` added, `holders_trend` danger needs a
  falling price, exit cost priced across pools for spread established tokens (see "v1.4 run" above for
  the misses behind each). The one threshold introduced, a price down ≥ 20% for a `holders_trend`
  danger, sits far from both groups it separates (+17% and −2% on the two healthy tokens, −44% to −100%
  on the dead ones); the 30-day and $50k lines of `borrowed_name` are the engine's existing "young"
  (`ESTABLISHED_LISTED.minPoolAgeDays`) and "modest liquidity" (`T.liquidityUsd.warn`) lines.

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
