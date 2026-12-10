import type {
  Dec,
  HoldersChartResponse,
  LiquidityEventsResponse,
  PoolAttributes,
  TokenAttributes,
  TokenInfoResponse,
  TopHoldersResponse,
  TopTradersResponse,
  TradesResponse,
} from "../coingecko/types";
import { ageShort, num, pctShort, ratioShort, usdShort } from "../lib/num";
import type { CoinMeta } from "./coins";
import { famousBorrowed, issuerPrefixed } from "./famous";
import { exitImpactPct, PAYOUT_MINTS, payoutPools, realReserveUsd, saneTotalUsd, sellImpactPct, type PoolView } from "./pools";
import type { RichSignal, Severity, SignalId } from "./types";

export type InfoAttrs = TokenInfoResponse["data"]["attributes"];

/** Everything the engine knows about a token. Missing pieces (failed calls) are null and their signals are skipped. */
export interface Facts {
  mint: string;
  now: number;
  token: TokenAttributes;
  info: InfoAttrs | null;
  pools: PoolView[];
  mainPool: PoolView | null;
  /** /pools/{main} with volume breakdown (full depth only). */
  poolDetail: PoolAttributes | null;
  topHolders: TopHoldersResponse | null;
  holdersChart: HoldersChartResponse | null;
  topTraders: TopTradersResponse | null;
  trades: TradesResponse | null;
  liquidityEvents: LiquidityEventsResponse | null;
  /** v1.2: CoinGecko coin (rank, categories) of a listed token, when it had to be looked up. */
  coin?: CoinMeta | null;
  /**
   * The coin record was needed but CoinGecko could not answer now (the snapshot's `missing` has `coin:...`), so
   * `coin` is null without meaning "no categories": whether the token is issuer-backed is not known.
   */
  coinMissing?: boolean;
  /** v1.2: well-known coin sharing this token's ticker or name; undefined = not checked, null = none. */
  lookalike?: Lookalike | null;
  /** v1.2: hourly closes of the last 7 days, oldest first (full depth). */
  closes?: Array<[number, number]> | null;
}

/** A CoinGecko-ranked coin with the same ticker or name but another contract. */
export interface Lookalike {
  id: string;
  name: string;
  symbol: string;
  rank: number;
  /** The token's X handle is that coin's. */
  sameTwitter: boolean;
}

/** Starting thresholds from PLAN.md section 6, calibrated on recorded fixtures (see README). */
export const T = {
  // Under `nearlyEmpty` there is nothing to sell into: that headline speaks before `few_sellers`.
  liquidityUsd: { warn: 50_000, danger: 10_000, nearlyEmpty: 1_000 },
  poolAgeHours: { warn: 24, danger: 1 },
  // 24h price change of a not-established token; pumps this steep on young pools usually reverse.
  priceSpikeH24Pct: { warn: 300 },
  top10Pct: { warn: 30, danger: 50 },
  devPct: { warn: 10, danger: 20 },
  sellPressure: { warnRatio: 2, dangerRatio: 4, dangerPriceChangeH1: -30, minTxH1: 20, minVolumeUsdH1: 1_000 },
  // Up to `inLine` the valuation reads "in line with liquidity"; above it (up to `warn`) it is a note, not a pass.
  fdvToLiquidity: { inLine: 20, warn: 100, danger: 500 },
  // GeckoTerminal gives brand-new tokens a default score of ~19.7, so "< 20" would flag missing data, not evidence.
  // Titles of scores that are not red flags: < `fair` low (a note), `fair`–`high` fair, from `high` up high.
  gtScore: { warn: 40, danger: 15, fair: 50, high: 75 },
  exitImpact1000Pct: { warn: 5, danger: 20 },
  uniqueBuyers: { warnRatio: 0.2, minBuys24h: 50 },
  // Holder counts jitter by a few tenths of a percent; only a real decline is a warning.
  // v1.4: danger also needs the main-pool price down at least 20% over 24 h or 6 h (see holdersTrend).
  // The price only "held" when the main pool actually traded in those 24 h (a quiet pool reports 0%).
  holdersTrend24hPct: { warn: -2, danger: -10, dangerNeedsPriceChangePct: -20, priceHeldMinTxH24: 20, priceHeldMinVolumeUsdH24: 1_000 },
  insiderPnlPct: { warn: 1_900 }, // +1900% = position worth 20x its cost
  largeSellShareOfLiquidityPct: { warn: 5 },
  largeSellMinLiquidityUsd: 1_000,
  liquidityRemovedPct: { warn: 10, danger: 30 },
  // Withdrawals worth less than this are a note: the pool was already nearly empty (`liquidity` grades what is left).
  liquidityRemovedMinUsd: 1_000,
  topHolderSample: 10,
  // Holder shares that add up to more than this (100% plus rounding) are inconsistent data, not a concentration.
  holderShareMaxPct: 100.5,
  // An unlabelled top holder is taken for a pool when its share is within this of the pool's live share
  // (percentage points, or this fraction of the pool's share when larger): holder lists can be hours old.
  poolHolderMatch: { pts: 1, ratio: 0.1 },
  // v1.2. Almost nobody sells: a honeypot or a wallet-limited token (sellers per buyer, main pool, 24 h).
  fewSellers: { minBuyers: 100, warnRatio: 0.35, dangerRatio: 0.2 },
  // v1.2. Fall of the main pool's price within 24 h, 6 h or 1 h, not-established tokens.
  priceCrashPct: { warn: -50, danger: -80 },
  // v1.2. Last hourly close below the highest close of the last 7 days (full depth).
  drawdownPct: { warn: 75, danger: 90 },
  // v1.2. Pools holding less of the supply than this are not assumed to be among the 10 largest holders.
  poolShareMinPct: 1,
  top40Pct: { warn: 80 },
  lpUnlocked: { maxPoolAgeDays: 7, warnBelowLockedPct: 50 },
  // v1.2. Same ticker or name as a coin CoinGecko ranks this high.
  impersonationMaxRank: 500,
} as const;

/** The liquidity detail explains the listed reserve when the pool can pay out less than this share of it. */
const LOPSIDED_NOTE_RATIO = 0.75;
/** ...and only for a listed reserve worth mentioning. */
const LOPSIDED_NOTE_MIN_USD = 1_000;

/** Contract v1.1 "established": main pool at least this old and this deep (when not listed or verified). */
export const ESTABLISHED_POOL = { minAgeDays: 180, minReserveUsd: 1_000_000 } as const;

/**
 * v1.2: a listing alone is not enough (young tokens get CoinGecko ids and GeckoTerminal checkmarks within days):
 * a listed token is established once its main pool is a month old or CoinGecko ranks it in the top 1000.
 */
export const ESTABLISHED_LISTED = { minPoolAgeDays: 30, maxRank: 1000 } as const;

/** CoinGecko categories of issuer-backed assets, whose issuers keep mint and freeze authority on purpose. */
const ISSUER_CATEGORY = /stablecoin|liquid stak|wrapped|bridged/i;

export function coinIdOf(f: Facts): string | null {
  return f.info?.coingecko_coin_id ?? f.token.coingecko_coin_id ?? null;
}

/** CoinGecko lists it (coin id) or GeckoTerminal verified it. */
export function isListed(f: Facts): boolean {
  return f.info?.gt_verified === true || !!coinIdOf(f);
}

/** Age of the main pool in days, or null. */
export function mainPoolAgeDays(f: Facts): number | null {
  const created = f.mainPool?.createdAt ? Date.parse(f.mainPool.createdAt) : NaN;
  return Number.isFinite(created) ? (f.now - created) / 86_400_000 : null;
}

/**
 * Whether the verdict needs the CoinGecko coin record (one `/coins/{id}` call, cached a day): to rank a listed
 * token whose main pool is younger than a month, or to read the categories of one with an active authority.
 */
export function needsCoin(f: Facts): boolean {
  if (!coinIdOf(f)) return false;
  const age = mainPoolAgeDays(f);
  if (age === null || age < ESTABLISHED_LISTED.minPoolAgeDays) return true;
  return authorityActive(f.info?.mint_authority) === true || authorityActive(f.info?.freeze_authority) === true;
}

/**
 * Issuer-backed tokens (stablecoins, wrapped and liquid-staking assets) keep mint and freeze authority on
 * purpose. v1.2: CoinGecko files it under one of those categories and GeckoTerminal verifies it; a listing or a
 * checkmark alone is too easy for a scam to obtain to excuse a live mint authority.
 */
export function isIssuerBacked(f: Facts): boolean {
  return f.info?.gt_verified === true && !!coinIdOf(f) && (f.coin?.categories ?? []).some((c) => ISSUER_CATEGORY.test(c));
}

/** CoinGecko categories of tokenized stocks and other real-world assets, whose names are the asset's own. */
const TOKENIZED_CATEGORY = /tokeni[sz]ed|real[- ]world asset/i;

/**
 * v1.4: an issuer's tokenized asset ("Trump Media & Technology Group Corp. Common Stock - Backpack Securities"):
 * CoinGecko files it as tokenized or a real-world asset and GeckoTerminal verifies it. Its name is the underlying
 * asset's, so `borrowed_name` does not apply. Categories are known when the verdict already read the coin record
 * (a pool younger than 30 days, or an active mint or freeze authority, as tokenized assets keep).
 */
export function isTokenizedAsset(f: Facts): boolean {
  return f.info?.gt_verified === true && !!coinIdOf(f) && (f.coin?.categories ?? []).some((c) => TOKENIZED_CATEGORY.test(c));
}

/**
 * Contract v1.1/v1.2: CoinGecko-listed or `gtVerified`, with a main pool at least 30 days old or a CoinGecko
 * rank within the top 1000; or a main pool older than 180 days holding at least $1M. Wrapped SOL, USDC and USDT (the
 * settlement assets other tokens are quoted in) always are: the pools listed for them are other tokens' pools.
 */
export function isEstablished(f: Facts): boolean {
  if (PAYOUT_MINTS.has(f.mint)) return true;
  const age = mainPoolAgeDays(f);
  if (isListed(f)) {
    if (age !== null && age >= ESTABLISHED_LISTED.minPoolAgeDays) return true;
    const rank = f.coin?.rank;
    if (typeof rank === "number" && rank <= ESTABLISHED_LISTED.maxRank) return true;
  }
  const p = f.mainPool;
  return !!p && age !== null && age >= ESTABLISHED_POOL.minAgeDays && p.reserveUsd >= ESTABLISHED_POOL.minReserveUsd;
}

/** Regular DEXes: a token whose main pool trades on one of these has left its launchpad curve. */
const AMM_DEX = /^(pumpswap|raydium|raydium-clmm|raydium-cp-swap|orca|meteora)$/;

/**
 * Still trading on a launchpad bonding curve (pump.fun and the like): its main pool is one, or the launchpad says
 * the curve is not completed. That flag can outlive a graduation (AU79 and BITPE on PumpSwap, wifout on Raydium
 * still read `completed: false`), so it does not count once the main pool is on a regular DEX.
 */
export function onBondingCurve(f: Facts): boolean {
  if (f.mainPool?.bondingCurve) return true;
  const lp = f.info?.launchpad_details ?? f.token.launchpad_details;
  return lp?.completed === false && !(f.mainPool && AMM_DEX.test(f.mainPool.dex));
}

/**
 * Share of the supply (%) sitting in the token's own liquidity pools, from live pool composition
 * (`base_token_balance` / `normalized_total_supply`). Fake pools are left in: their creator controls them.
 */
export function poolSharePct(f: Facts): number | null {
  const shares = poolShares(f);
  return shares === null ? null : Math.min(100, shares.reduce((s, x) => s + x, 0));
}

/**
 * Live share of the supply (%) of each of the token's pools holding at least `T.poolShareMinPct` (small pools are
 * unlikely to be among the largest holders), largest first; null when no pool's composition is known, or when a pool
 * holds more than the whole supply (CBUCKS, JOB: CoinGecko's supply figure is below the pool's balance, so no share
 * computed from it can be told apart from a stale label).
 */
export function poolShares(f: Facts): number[] | null {
  const supply = num((f.token as TokenAttributes & { normalized_total_supply?: Dec }).normalized_total_supply);
  if (supply === null || supply <= 0) return null;
  const out: number[] = [];
  let known = false;
  for (const p of f.pools) {
    if (p.fake || p.tokenBalance === null) continue;
    known = true;
    const share = (100 * p.tokenBalance) / supply;
    if (share > T.holderShareMaxPct) return null;
    if (share >= T.poolShareMinPct && share <= 100) out.push(share);
  }
  return known ? out.sort((a, b) => b - a) : null;
}

/**
 * USD liquidity that can be real (`market.liquidityUsd` and the liquidity grade): the spread total of an
 * established token (see `spreadLiquidityUsd`), else the main pool's `liquidityUsd`, or (without a main pool)
 * the sane part of the listed pools.
 */
export function realLiquidityUsd(f: Facts): number | null {
  if (f.mainPool) return spreadLiquidityUsd(f) ?? f.mainPool.liquidityUsd;
  if (f.pools.length === 0) return null;
  // Without fake pools CoinGecko's total is the better number: it covers more pools than the top ones listed.
  const total = num(f.token.total_reserve_in_usd);
  if (!f.pools.some((p) => p.fake) && total !== null) return total;
  return f.pools.reduce((s, p) => s + realReserveUsd(p), 0);
}

/**
 * Liquidity of an established token spread across many pools: its sane total (`saneTotalUsd`: CoinGecko's total
 * reserve less what listed pools claim beyond what they hold) when that is at least twice the main pool's.
 * Swaps route across all pools, so the main pool alone understates the exit. Only for established tokens: an
 * unlisted token's total can include fake-reserve pools CoinGecko does not list among its top pools.
 */
export function spreadLiquidityUsd(f: Facts): number | null {
  if (!f.mainPool || !isEstablished(f)) return null;
  const total = num(f.token.total_reserve_in_usd);
  if (total === null) return null;
  const sane = saneTotalUsd(f.pools, total);
  return sane >= 2 * f.mainPool.liquidityUsd ? sane : null;
}

const SRC = {
  info: "tokens/{mint}/info",
  token: "tokens/{mint}",
  topPools: "tokens/{mint}?include=top_pools",
  pool: "pools/{pool}",
  holdersChart: "tokens/{mint}/holders_chart",
  topHolders: "tokens/{mint}/top_holders",
  topTraders: "tokens/{mint}/top_traders",
  trades: "tokens/{mint}/trades",
  liquidityEvents: "pools/{pool}/liquidity_events",
  tokenOhlcv: "tokens/{mint}/ohlcv/hour",
  coinSearch: "search?query={symbol}",
} as const;

/**
 * v1.4: USD on the side sellers are paid from, summed over the listed pools of an established token whose liquidity
 * is spread (`spreadLiquidityUsd`), or null when that rule does not apply or the sum adds nothing to the main pool.
 * A pool counts when it is a DEX pool against SOL, USDC or USDT that is neither fake, lopsided nor drained
 * (`payoutPools`; the main pool always counts), at most at what it can pay out. Pools CoinGecko does not list are
 * left out: on DRIFT (main pool $7k of $117k) counting them at half their reserve read 1.6% for a $1,000 sell that
 * cost 6.7% on Jupiter, while the listed pools read 14%; an exit estimate should err high, not low.
 */
export function spreadExitLiqUsd(f: Facts): number | null {
  const p = f.mainPool;
  if (!p || spreadLiquidityUsd(f) === null) return null;
  const pools = payoutPools(f.pools);
  if (!pools.includes(p)) pools.push(p);
  const q = pools.reduce((s, x) => s + Math.min(x.exitLiqUsd, x.liquidityUsd), 0);
  return q > p.exitLiqUsd ? q : null;
}

/**
 * Price impact (%) of selling `usd` of the token (`exit_cost` and `exit`). Into the main pool; for an established
 * token whose liquidity is spread across pools, across all of them as parallel liquidity (`spreadExitLiqUsd`):
 * constant-product pools with a sell split in proportion to their payout sides Q_i each take X / (Q + X),
 * Q = sum(Q_i), which is the best split for small sells (it equalizes their marginal prices). Swaps route across
 * pools, so the main pool alone overstates the cost. Never read as worse than the main pool alone.
 */
export function exitImpact(f: Facts, usd: number): number | null {
  const p = f.mainPool;
  if (!p) return null;
  const main = exitImpactPct(p, usd);
  const q = spreadExitLiqUsd(f);
  const spread = q === null ? null : sellImpactPct(q, usd);
  if (spread === null) return main;
  return main === null ? spread : Math.min(main, spread);
}

/**
 * Why each fact matters to a buyer: one plain line per signal id, the same whatever the severity
 * (the engine replaces it for capped signals of established tokens). Never "safe" or "guaranteed".
 */
export const WHY: Record<SignalId, string> = {
  mint_authority: "Whoever holds mint authority can print new tokens at any time and dilute every holder.",
  freeze_authority: "Whoever holds freeze authority can lock any wallet's tokens so they cannot be sold.",
  honeypot: "A honeypot lets you buy but blocks or heavily taxes selling, so the money cannot come back out.",
  liquidity: "Liquidity is the money you sell into; a thin pool means a big loss on exit and is easy to drain.",
  pool_age: "Most rug pulls happen within hours of a pool being created, before a track record exists.",
  price_spike: "A price that multiplied in a day is mostly early buyers' profit; late buyers carry the risk when it reverses.",
  top10_share: "When a few wallets hold most of the supply, any one of them can crash the price by selling.",
  dev_share: "A creator holding a large stake can sell it into buyers at any moment.",
  sell_pressure: "When sells far outnumber buys, holders, often insiders, are heading for the exit.",
  fdv_liquidity: "When the valuation dwarfs the pool, only a small part of that value can actually be sold.",
  gt_score: "GeckoTerminal's score sums up liquidity, holders, age and token details in one number.",
  launchpad: "Bonding-curve tokens are minutes or hours old, and most never reach a DEX listing.",
  exit_cost: "Price impact is what you give up when you sell; it shows how much of your money can come back.",
  unique_buyers: "Many buys from a handful of wallets usually means bots inflating the volume.",
  holders_trend: "A shrinking holder count means people are selling out and leaving.",
  top_holders_labeled: "Pools and exchanges hold tokens for many people, so leaving them out shows real concentration.",
  insider_pnl: "Large wallets sitting on huge paper gains have a strong reason to sell.",
  early_traders_exited: "When the most profitable early traders have sold, later buyers are often their exit.",
  large_sells: "Single sells this large relative to liquidity can crash the price in one block.",
  liquidity_removed: "Pulling liquidity out of the pool is how most rug pulls end.",
  few_sellers: "When hundreds buy but almost nobody sells, selling is often blocked or limited to insiders.",
  price_crash: "A price that fell this far this fast usually means insiders sold out; buyers who stay carry the rest of the fall.",
  drawdown: "A token far below its recent peak has already cost most of its buyers their money; dead tokens look like this.",
  fake_liquidity: "A pool that claims more money than its trading could hold makes a near-worthless token look valuable.",
  impersonation: "Copycat tokens borrow a famous coin's name so buyers think they are getting the real one.",
  lp_unlocked: "Liquidity that is not locked can be withdrawn by its owner at any moment, which ends the market for everyone else.",
  top40_share: "When a few dozen wallets hold nearly all of the supply, they set the price, not the market.",
  bonding_curve: "Bonding-curve tokens are minutes or hours old, and most never reach a DEX listing.",
  borrowed_name: "Copycat tokens borrow a famous token's name so buyers think they are getting it, or something tied to it.",
};

function sig(
  id: SignalId,
  severity: Severity,
  title: string,
  detail: string,
  value: string | null,
  source: string,
  headline: string = title,
): RichSignal {
  return { id, severity, title, detail, value, source, why: WHY[id], headline };
}

/** "yes" / "no" / address / null -> true (active), false (revoked), null (unknown). */
export function authorityActive(v: string | boolean | null | undefined): boolean | null {
  if (v === null || v === undefined) return null;
  if (typeof v === "boolean") return v;
  const s = v.trim().toLowerCase();
  if (s === "" || s === "unknown") return null;
  if (s === "no" || s === "false" || s === "none" || s === "null") return false;
  return true; // "yes" or an authority address
}

// ---------------------------------------------------------------- fast signals (token + info)

export function mintAuthority(f: Facts): RichSignal | null {
  const a = authorityActive(f.info?.mint_authority);
  if (a === null) return null;
  return a
    ? sig("mint_authority", "danger", "Mint authority active", "Someone can still create new tokens and dilute holders.", null, SRC.info, "Mint authority is still active")
    : sig("mint_authority", "ok", "Mint authority revoked", "No one can create new tokens.", null, SRC.info);
}

export function freezeAuthority(f: Facts): RichSignal | null {
  const a = authorityActive(f.info?.freeze_authority);
  if (a === null) return null;
  return a
    ? sig("freeze_authority", "warn", "Freeze authority active", "Someone can freeze token accounts, blocking holders from selling.", null, SRC.info, "Freeze authority is still active")
    : sig("freeze_authority", "ok", "Freeze authority revoked", "No one can freeze your tokens.", null, SRC.info);
}

export function honeypot(f: Facts): RichSignal | null {
  const v = f.info?.is_honeypot;
  const yes = v === true || (typeof v === "string" && v.toLowerCase() === "yes");
  const no = v === false || (typeof v === "string" && v.toLowerCase() === "no");
  if (yes) return sig("honeypot", "danger", "Honeypot detected", "CoinGecko flags this token as a honeypot: buyers may be unable to sell.", null, SRC.info, "Flagged as a honeypot: selling may be blocked");
  if (no) return sig("honeypot", "ok", "No honeypot detected", "CoinGecko found no sell restriction.", null, SRC.info);
  return null;
}

/**
 * USD rounded down, for an amount under the nearly-empty line: $999.6 reads "$999", never the "$1000" of the $1k
 * line, and "$0" means none at all. Local to the liquidity signal; `usdShort` itself rounds.
 */
const floorUsd = (u: number) => usdShort(u >= 10 ? Math.floor(u) : Math.floor(u * 100 + 1e-9) / 100);

/** Title of a liquidity pass: "Deep liquidity" only from this much. */
const DEEP_LIQUIDITY_USD = 250_000;

export function liquidity(f: Facts): RichSignal | null {
  const p = f.mainPool;
  const curve = onBondingCurve(f);
  // An amount in the detail reads as the value does: rounded down under the nearly-empty line.
  const amount = (u: number) => (!curve && u < T.liquidityUsd.nearlyEmpty ? floorUsd(u) : usdShort(u));
  if (!p) {
    const real = realLiquidityUsd(f);
    if (real === null) return null;
    // Only lopsided pools are listed: the token's total reserve, or only the sane part of its pools when some are fake.
    const fake = f.pools.some((x) => x.fake);
    return grade(real, fake ? `Leaving out pools with a reserve that cannot be real, its pools hold ${amount(real)}.` : `Its pools hold ${amount(real)} of this token in total.`, "its pools");
  }
  const spread = spreadLiquidityUsd(f);
  if (spread !== null) {
    return grade(spread, `Its pools hold ${amount(spread)} in total; the largest one holds ${amount(p.liquidityUsd)}.`, "its pools");
  }
  const impact = exitImpactPct(p, 1000);
  const tail = impact !== null && impact >= T.exitImpact1000Pct.warn ? `; a $1,000 sell would move the price by about ${pctShort(impact)}` : "";
  const where = curve ? "its bonding curve" : "the main pool";
  // The listed reserve outlived a withdrawal, or is nearly all token: say so, since other apps may still show it.
  const listed = num(p.attrs.reserve_in_usd) ?? 0;
  const stale = p.drained
    ? ` (its listed reserve of ${usdShort(listed)} is out of date: the pool was emptied)`
    : p.liquidityUsd < LOPSIDED_NOTE_RATIO * p.reserveUsd && p.reserveUsd >= LOPSIDED_NOTE_MIN_USD
      ? ` that sellers can draw on (its listed reserve of ${usdShort(p.reserveUsd)} is mostly this token, with ${usdShort(Math.max(0, p.otherLiqUsd ?? 0))} on the other side)`
      : "";
  return grade(p.liquidityUsd, `${curve ? "Its bonding curve" : "The main pool"} holds ${amount(p.liquidityUsd)}${stale}${tail}.`, where);

  function grade(usd: number, detail: string, where: string): RichSignal {
    const v = usdShort(usd);
    // v1.2: thin liquidity is what a bonding curve is; the headline names the cause.
    const thin = curve ? "Still on a bonding curve" : `Thin liquidity: only ${v} in ${where}`;
    // v1.4: next to nothing left to sell into says more than who bought and sold, so it speaks before few_sellers.
    if (!curve && usd < T.liquidityUsd.nearlyEmpty) {
      // Rounded down, so the amount never reads as the $1k line ($999.6 is "$999", not "$1000"); "$0" is none at all.
      const left = floorUsd(usd);
      const s =
        left === "$0"
          ? sig("liquidity", "danger", "No liquidity left to sell into", detail, left, SRC.topPools, "No liquidity left to sell into")
          : sig("liquidity", "danger", "Almost no liquidity", detail, left, SRC.topPools, `Almost no liquidity: ${left} left to sell into`);
      return { ...s, headlineBefore: "few_sellers" };
    }
    if (usd < T.liquidityUsd.danger) return sig("liquidity", "danger", "Thin liquidity", detail, v, SRC.topPools, thin);
    if (usd < T.liquidityUsd.warn) return sig("liquidity", "warn", "Modest liquidity", detail, v, SRC.topPools, curve ? "Still on a bonding curve" : `Modest liquidity: ${v} in ${where}`);
    // v1.4 wording: $50k is a pass, not "deep". Banded on the amount as shown (whole thousands from $100k), so
    // $249.6k, shown as "$250k", is deep.
    const deep = Math.round(usd / 1000) * 1000 >= DEEP_LIQUIDITY_USD;
    return sig("liquidity", "ok", deep ? "Deep liquidity" : "Fair liquidity", detail, v, SRC.topPools);
  }
}

export function poolAge(f: Facts): RichSignal | null {
  const created = f.mainPool?.createdAt ? Date.parse(f.mainPool.createdAt) : NaN;
  if (!Number.isFinite(created)) return null;
  const ms = f.now - created;
  const hours = ms / 3_600_000;
  const v = ageShort(ms);
  const human = humanAge(ms);
  if (hours < T.poolAgeHours.danger) return sig("pool_age", "danger", "Brand-new pool", `The main pool was created ${human} ago.`, v, SRC.topPools, `Brand-new pool: created ${human} ago`);
  if (hours < T.poolAgeHours.warn) return sig("pool_age", "warn", "Young pool", `The main pool was created ${human} ago.`, v, SRC.topPools, `Young pool: created ${human} ago`);
  // v1.4 wording: a pass from a day old, but "established" only from a month (the age half of `isEstablished`).
  // Banded on the days as shown, so the title never contradicts its value: "7d" is "a few weeks old", not "under a week".
  const shownDays = v.endsWith("d") ? Number(v.slice(0, -1)) : 0;
  const title = shownDays < POOL_WEEK_DAYS ? "Pool under a week old" : shownDays < POOL_MONTH_DAYS ? "Pool a few weeks old" : "Established pool";
  return sig("pool_age", "ok", title, `The main pool was created ${human} ago.`, v, SRC.topPools);
}

const POOL_WEEK_DAYS = 7;
const POOL_MONTH_DAYS = ESTABLISHED_LISTED.minPoolAgeDays;

/** v1.1: a not-established token whose price multiplied within 24 hours. */
export function priceSpike(f: Facts): RichSignal | null {
  if (isEstablished(f)) return null;
  const ch = basePriceChange(f, "h24");
  if (ch == null || ch < T.priceSpikeH24Pct.warn) return null;
  const rise = `${Math.round(ch).toLocaleString("en-US")}%`;
  // The headline quotes the value as it is ("+2,826%"), so clients can tell which signal it is about.
  return sig("price_spike", "warn", "Price spike", `The price rose ${rise} in 24 hours.`, `+${rise}`, SRC.topPools, `Price +${rise} in 24 hours`);
}

/** Main pool's price change (%) of the judged token; null when the token is the pool's quote (the number is the other token's). */
function basePriceChange(f: Facts, w: "h1" | "h6" | "h24"): number | null {
  const p = f.mainPool;
  if (!p || p.tokenSide !== "base") return null;
  return num(p.attrs.price_change_percentage?.[w]);
}

/**
 * v1.2: a not-established token whose price collapsed within 24 hours, 6 hours or the last hour (a crash right
 * after a pump: PQC was -76% in the hour and still +63% on the day). The worst of the three windows is reported,
 * the shortest of those that tie.
 */
export function priceCrash(f: Facts): RichSignal | null {
  if (isEstablished(f)) return null;
  const h6 = basePriceChange(f, "h6");
  const h1 = basePriceChange(f, "h1");
  const changes = [basePriceChange(f, "h24"), h6, h1].filter((x): x is number => x !== null);
  if (!changes.length) return null;
  const worst = Math.min(...changes);
  if (worst > T.priceCrashPct.warn) return null;
  const v = `-${pctShort(-worst)}`;
  // Windows that tie name the shortest: a pool younger than an hour reports one change in all three.
  const span = worst === h1 ? "1 hour" : worst === h6 ? "6 hours" : "24 hours";
  const detail = `The price fell ${pctShort(-worst)} in ${span}.`;
  if (worst <= T.priceCrashPct.danger) return sig("price_crash", "danger", "Price crashed", detail, v, SRC.topPools, `Price down ${pctShort(-worst)} in ${span}`);
  // A price that halved says more than who bought and sold: among warnings it speaks before few_sellers. Clients
  // keep their own copy of the headline order, which does not know that, so this headline quotes the value as it is
  // ("-76%", as price_spike does): they look for the signal a headline is about by its title or its value first.
  return { ...sig("price_crash", "warn", "Price falling hard", detail, v, SRC.topPools, `Price ${v} in ${span}`), headlineBefore: "few_sellers" };
}

/**
 * v1.2: almost nobody sells while many buy (24 h), in the pool where most wallets buy this token: the main pool,
 * or a lopsided one when that is where the buying happens (fake-reserve scams trade there). Bonding curves and
 * pools quoting this token against another (their buyers are this token's sellers) are skipped.
 */
export function fewSellers(f: Facts): RichSignal | null {
  if (onBondingCurve(f)) return null;
  const buyersOf = (p: PoolView) => p.attrs.transactions?.h24?.buyers ?? 0;
  const pool = f.pools
    .filter((p) => p.tokenSide === "base" && !p.bondingCurve)
    .reduce<PoolView | null>((a, b) => (!a || buyersOf(b) > buyersOf(a) ? b : a), null);
  if (!pool) return null;
  const tx = pool.attrs.transactions?.h24;
  const buyers = tx?.buyers ?? 0;
  const sellers = tx?.sellers ?? 0;
  if (buyers < T.fewSellers.minBuyers) return null;
  const ratio = sellers / buyers;
  const b = count(buyers);
  const sl = count(sellers);
  // v1.4 wording: the counts the detail names ("25/1,970" sellers/buyers), not a bare ratio.
  const v = `${sl}/${b}`;
  // Name the pool the counts come from: the main pool, or another one when that is where most wallets buy
  // (on the main pool's own DEX, "another <DEX> pool": "its most active pool (PumpSwap)" would read as the main one).
  const where =
    pool === f.mainPool
      ? "its main pool"
      : f.mainPool && pool.dex === f.mainPool.dex
        ? `another ${dexName(pool.dex)} pool, where most wallets buy,`
        : `its most active pool (${dexName(pool.dex)})`;
  const sellersWord = sellers === 1 ? "seller" : "sellers";
  if (ratio < T.fewSellers.dangerRatio) {
    const detail = `${b} wallets bought in ${where} in 24 hours, only ${sl} sold.`;
    return sig("few_sellers", "danger", "Few sellers", detail, v, SRC.topPools, `${b} buyers but only ${sl} ${sellersWord} in 24h`);
  }
  if (ratio < T.fewSellers.warnRatio) {
    // The warn band (a seller for every 3 to 5 buyers) is a plain count: hundreds of sellers are not "almost nobody".
    const detail = `${b} wallets bought in ${where} in 24 hours, ${sl} sold.`;
    return { ...sig("few_sellers", "warn", "Fewer sellers than buyers", detail, v, SRC.topPools, `${sl} ${sellersWord} for ${b} buyers in 24h`), why: FEW_SELLERS_WARN_WHY };
  }
  return sig("few_sellers", "ok", "Buyers and sellers both active", `${b} wallets bought and ${sl} sold in ${where} in 24 hours.`, v, SRC.topPools);
}

/** Why of `few_sellers` in its warn band; the danger band keeps `WHY.few_sellers`. */
const FEW_SELLERS_WARN_WHY = "Far more wallets buying than selling can mean selling is restricted; it is also common in a token's first hours.";

/** v1.2: a pool of this token claims a reserve its other side and its trading cannot back. */
export function fakeLiquidity(f: Facts): RichSignal | null {
  if (isEstablished(f)) return null;
  const fake = f.pools.filter((p) => p.fake);
  if (!fake.length) return null;
  const top = fake.reduce((a, b) => (b.reserveUsd > a.reserveUsd ? b : a));
  const v = usdShort(top.reserveUsd);
  const backing = usdShort(Math.max(0, top.otherLiqUsd ?? 0));
  const detail = `A pool on ${dexName(top.dex)} claims ${v} of reserve, nearly all of it this token, against ${backing} on the other side${fake.length > 1 ? `; ${fake.length} pools look like this` : ""}. That reserve is left out of liquidity.`;
  return sig("fake_liquidity", "danger", "Fake liquidity", detail, v, SRC.topPools, `Pool claims ${v} of liquidity that is not real`);
}

/** v1.2: same ticker or name as a coin CoinGecko ranks in the top 500 (not-established tokens). */
export function impersonation(f: Facts): RichSignal | null {
  const l = f.lookalike;
  if (!l || isEstablished(f)) return null;
  // v1.4: `borrowed_name` already warns about this coin (same ticker); one warning per fact, unless the X account is copied too.
  const b = borrowedName(f);
  if (!l.sameTwitter && b?.severity === "warn" && b.value?.toLowerCase() === l.symbol.toLowerCase()) return null;
  const who = `${l.name} (${l.symbol.toUpperCase()}, CoinGecko rank ${l.rank})`;
  if (l.sameTwitter)
    return sig("impersonation", "danger", "Impersonates a known coin", `This token uses the name or ticker of ${who} and even its X account, but it is a different contract.`, l.symbol.toUpperCase(), SRC.coinSearch, `Poses as ${l.name}, but it is a different token`);
  return sig("impersonation", "warn", "Look-alike of a known coin", `This token shares the name or ticker of ${who}, but it is a different contract.`, l.symbol.toUpperCase(), SRC.coinSearch, `Same name as ${l.name}, but a different token`);
}

/**
 * Established by its own standing, not by a CoinGecko listing alone (which copycats obtain too): a CoinGecko rank
 * within the top 1000, or a main pool older than 180 days holding at least $1M.
 */
export function establishedByStanding(f: Facts): boolean {
  const rank = f.coin?.rank;
  if (typeof rank === "number" && rank <= ESTABLISHED_LISTED.maxRank) return true;
  const age = mainPoolAgeDays(f);
  const p = f.mainPool;
  return !!p && age !== null && age >= ESTABLISHED_POOL.minAgeDays && p.reserveUsd >= ESTABLISHED_POOL.minReserveUsd;
}

/**
 * v1.4 (fast, no network call): the name or ticker uses a famous Solana token's (`famous.ts`: "Bonk Level Saviour",
 * "BONK2.0", "cat wif sword") and the mint is not that token's. Warn while the token is young
 * (main pool under 30 days, or age unknown) or thin (liquidity under $50k, or unknown), when copycats do their
 * damage; otherwise a note. Silent
 * for tokens established by their own standing (rank or a deep long-lived pool) and issuer-backed ones (e.g. Jupiter
 * Staked SOL, Jupiter USD), whose names name their issuer; for issuers' tokenized assets (`isTokenizedAsset`: a
 * tokenized Trump Media stock is named after the company, not the TRUMP coin); also for the issuer's own products
 * named with its prefix ("jupiter lend JUPUSD") once GeckoTerminal verified them, CoinGecko lists them and their pool
 * is a month old. The warning's last sentence names a known fact: new, a thin pool, or what could not be checked.
 */
export function borrowedName(f: Facts): RichSignal | null {
  const name = f.token.name ?? f.info?.name;
  const b = famousBorrowed(f.mint, name, f.token.symbol ?? f.info?.symbol);
  if (!b || establishedByStanding(f) || isIssuerBacked(f) || isTokenizedAsset(f) || issuerProduct(f, name)) return null;
  const { famous, term } = b;
  const age = mainPoolAgeDays(f);
  const liq = realLiquidityUsd(f);
  const isNew = age !== null && age < ESTABLISHED_LISTED.minPoolAgeDays;
  const isThin = liq !== null && liq < T.liquidityUsd.warn;
  const other = `${famous.mint.slice(0, 4)}…${famous.mint.slice(-4)}`;
  const detail = `Its name or ticker uses "${term}" from ${famous.name} (${famous.symbol}), but it is a different token: ${famous.symbol}'s contract is ${other}.`;
  if (isNew || isThin || age === null || liq === null) {
    // The clause names a fact that is known: new, a thin pool, or what could not be checked.
    const unknown = [age === null ? "its pool's age" : null, liq === null ? "its liquidity" : null].filter(Boolean).join(" and ");
    const tail = isNew
      ? "Copycats like this, while it is new, count on buyers mixing them up."
      : isThin
        ? "Copycats like this, while its pool is thin, count on buyers mixing them up."
        : `Copycats like this count on buyers mixing them up, and ${unknown} cannot be checked.`;
    return sig("borrowed_name", "warn", "Borrows a famous name", `${detail} ${tail}`, famous.symbol, SRC.token, `Uses ${famous.name}'s name, but it is not ${famous.symbol}`);
  }
  return sig("borrowed_name", "info", "Borrows a famous name", `${detail} It has its own trading history; make sure it is the token you mean.`, famous.symbol, SRC.token);
}

/**
 * A famous issuer's own product, named with its prefix ("Jupiter Lend USDC", "Jito Staked SOL"): only with a
 * GeckoTerminal check mark, a CoinGecko listing and an established pool, since a prefix alone is easy to copy.
 */
function issuerProduct(f: Facts, name: string | null | undefined): boolean {
  return f.info?.gt_verified === true && !!coinIdOf(f) && isEstablished(f) && issuerPrefixed(name) !== null;
}

function humanAge(ms: number): string {
  const min = Math.max(0, Math.round(ms / 60_000));
  if (min < 60) return `${min} minute${min === 1 ? "" : "s"}`;
  const h = Math.round(min / 60);
  if (h < 48) return `${h} hour${h === 1 ? "" : "s"}`;
  const d = Math.round(h / 24);
  if (d < 60) return `${d} days`;
  return `${Math.round(d / 30)} months`;
}

/** What a top holder is, by its CoinGecko label. */
export type HolderKind = "pool" | "custody" | "program" | "wallet";

// Labels are matched on whole words ("Blockchain.com" holds no lock, "Liverpool" is not a pool); DEX and launchpad
// names only need to start a word ("PumpSwap", "Orca Whirlpool").
/** Liquidity pools and their authorities ("LP", "Pool Authority", "Raydium Authority V4", "Meteora DLMM Pool"). */
const POOL_LABEL = /\b(LP|pools?|amm|bonding|curve)\b|\b(raydium|orca|meteora)|\bpump(\.?fun|swap)?\b/i;
/**
 * Pool labels that are not a DEX pool: launchpad pools, bonding curves and their pool authorities ("Pool Authority",
 * "Pump.fun"). Live pool composition does not cover them, so their labels are taken as they are.
 */
const LAUNCHPAD_LABEL = /\b(pool authority|bonding|curve|launchpad)\b|\bpump(\.?fun)?\b(?!\s*\.?\s*(swap|amm|fun\s*amm))/i;
/** Exchanges, treasuries and team multisigs: they hold for many people (or a team), so only `top_holders_labeled` leaves them out. */
const CUSTODY_LABEL = /\b(exchange|cex|binance|coinbase|okx|bybit|kraken|kucoin|gate\.io|mexc|bitget|htx|treasury|squads|multisig|multi-sig)\b/i;
/** Other programs: burn and lock addresses, vaults, bridges. */
const PROGRAM_LABEL = /\b(vault|authority|program|burn|burned|burnt|lock|locked|locker|streamflow|bridge|wormhole|jupiter|incinerator)\b/i;

export function holderKind(label: string | null | undefined): HolderKind {
  if (!label) return "wallet";
  if (POOL_LABEL.test(label)) return "pool";
  if (CUSTODY_LABEL.test(label)) return "custody";
  if (PROGRAM_LABEL.test(label)) return "program";
  return "wallet";
}

/** A pool label that is not a DEX pool (launchpad pool, bonding curve, "Pool Authority"). */
export function isLaunchpadLabel(label: string | null | undefined): boolean {
  return !!label && holderKind(label) === "pool" && LAUNCHPAD_LABEL.test(label);
}

/** A pool, exchange, treasury or other program by its label (not a single trader's wallet). */
export function isInfraLabel(label: string | null | undefined): boolean {
  return holderKind(label) !== "wallet";
}

/** How concentrated the supply is outside pools and programs (`top10_share`, `top40_share`, `top_holders_labeled`). */
export interface HolderShare {
  /** Share (%) of the n largest holdings outside pools and programs, 0–100. */
  pct: number;
  /** Share (%) of the n largest holders as reported, pools included. */
  raw: number;
  /** Share (%) of the n largest holders left out as pools and programs (live pool share found nowhere included). */
  left: number;
  /** What was left out: pools, other programs or both. */
  leftKinds: { pools: boolean; programs: boolean };
  /** Holders basis: the labelled holder among the n largest with the most left out ("Streamflow Token Lock"). */
  largestLeft: { label: string; pct: number } | null;
  /** "holders": CoinGecko's labelled top-holder list (full depth); "distribution": the info distribution less live pool shares. */
  basis: "holders" | "distribution";
  /** Sum of all reported shares (top 40, or the whole list), to tell inconsistent data. */
  total: number;
  /** The reported shares add up to more than the whole supply (`T.holderShareMaxPct`). */
  inconsistent: boolean;
  /** Holders basis: what is left after pools and programs, largest first; exchanges and treasuries are kept. */
  holdings: Array<{ pct: number; kind: HolderKind }>;
  /** Holders basis: live pool share not found in the list, taken off the sum as the distribution basis does. */
  unfound: number;
}

const clampPct = (x: number) => Math.min(100, Math.max(0, x));
const sum = (xs: number[]) => xs.reduce((s, x) => s + x, 0);

/**
 * Share of the `n` largest holders outside the token's pools, from CoinGecko's holder distribution less the live
 * pool share (pool composition). This is what `top10_share` and `top40_share` are graded on whenever it is known, at
 * both depths, so a full verdict grades them as the fast one does.
 */
export function distributionShare(f: Facts, n: number): HolderShare | null {
  const d = f.info?.holders?.distribution_percentage;
  const top10 = num(d?.top_10);
  if (!d || top10 === null) return null;
  const top40 = top10 + (num(d["11_20"]) ?? 0) + (num(d["21_40"]) ?? 0);
  const raw = n <= 10 ? top10 : top40;
  const inPools = poolSharePct(f) ?? 0;
  const left = Math.min(inPools, Math.max(0, raw));
  return {
    pct: clampPct(raw - left),
    raw,
    left,
    leftKinds: { pools: left > 0, programs: false },
    largestLeft: null,
    basis: "distribution",
    total: top40,
    inconsistent: top40 > T.holderShareMaxPct,
    holdings: [],
    unfound: 0,
  };
}

/**
 * Share of the `n` largest holders outside pools and programs from CoinGecko's labelled top-holder list (full depth,
 * v1.4). Holders labelled as programs (burn, lock, vault, bridge) are left out. The list can be hours old, so pool
 * labels are checked against the live pool composition whenever it is known (or the token has a fake pool, whose
 * creator's holdings stay counted as at fast depth):
 * - DEX pool labels ("LP", "Raydium Authority V4") are left out only up to the live pool share; whatever a stale
 *   label claims beyond it has left the pool since and counts as held outside it (STRN: an "LP" label at 49%, 23%
 *   live; a pool drained to under 1% leaves its label nothing to cover);
 * - launchpad pool labels ("Pool Authority", bonding curves) are not DEX pools and are left out as labelled (Kumar:
 *   "Pool Authority" 88%, its DEX pools emptied); they use up the live pool share they match;
 * - an unlabelled holder whose share matches a live pool's is that pool (SAVIOUR: 83.5% unlabelled, its pool 84%
 *   live), and live pool share found nowhere in the list is taken off the sum.
 * Without live composition the labels are all there is.
 */
export function listShare(f: Facts, n: number): HolderShare | null {
  const listed = f.topHolders?.data?.attributes?.holders;
  if (!listed?.length) return null;
  const list = [...listed]
    .sort((a, b) => a.rank - b.rank)
    .map((h, idx) => ({ idx, label: h.label ?? null, pct: Math.max(0, num(h.percentage) ?? 0), kind: holderKind(h.label), launchpad: isLaunchpadLabel(h.label), out: 0, pool: false }));
  const total = sum(list.map((h) => h.pct));
  const raw = sum(list.slice(0, n).map((h) => h.pct));
  const live = poolShares(f);
  const checked = live !== null || f.pools.some((p) => p.fake);
  let budget = !checked ? Infinity : live === null ? 0 : Math.min(100, sum(live));
  // Programs and launchpad pools by their labels; launchpad pools use up the live share of the pools they are.
  for (const h of list) {
    if (h.kind === "program") h.out = h.pct;
    else if (h.kind === "pool" && h.launchpad) {
      h.out = h.pct;
      budget -= Math.min(h.pct, budget);
    }
  }
  // DEX pools: only up to what the pools hold now.
  for (const h of list) {
    if (h.kind !== "pool" || h.launchpad) continue;
    h.out = Math.min(h.pct, budget);
    budget -= h.out;
  }
  if (checked) {
    // Unlabelled pools: the holder whose share is closest to a live pool's, within the match tolerance.
    for (const s of live ?? []) {
      if (budget <= T.poolHolderMatch.pts) break;
      const tol = Math.max(T.poolHolderMatch.pts, T.poolHolderMatch.ratio * s);
      let best: (typeof list)[number] | null = null;
      for (const h of list) if (h.kind === "wallet" && !h.pool && Math.abs(h.pct - s) <= tol && (!best || Math.abs(h.pct - s) < Math.abs(best.pct - s))) best = h;
      if (!best) continue;
      best.out = Math.min(best.pct, budget);
      best.pool = true;
      budget -= best.out;
    }
  }
  const unfound = checked && budget > T.poolHolderMatch.pts ? budget : 0;
  // What was left out of the n largest holders only: a burn address at rank 15 changes nothing in the top 10.
  const top = list.slice(0, n).filter((h) => h.out > 0);
  const leftKinds = { pools: unfound > 0 || top.some((h) => h.kind !== "program"), programs: top.some((h) => h.kind === "program") };
  const named = top.filter((h) => h.label).reduce<(typeof list)[number] | null>((a, b) => (!a || b.out > a.out ? b : a), null);
  // A pool label's excess over the live share is held by someone: it counts as a wallet.
  const holdings = list
    .filter((h) => h.pct - h.out > 0)
    .map((h) => ({ pct: h.pct - h.out, kind: (h.kind === "pool" ? "wallet" : h.kind) as HolderKind }))
    .sort((a, b) => b.pct - a.pct);
  return {
    pct: clampPct(sum(holdings.slice(0, n).map((h) => h.pct)) - unfound),
    raw,
    left: Math.min(sum(top.map((h) => h.out)) + unfound, raw),
    leftKinds,
    largestLeft: named ? { label: named.label!, pct: named.out } : null,
    basis: "holders",
    total,
    inconsistent: total > T.holderShareMaxPct,
    holdings,
    unfound,
  };
}

/** What a holder share left out, as a phrase: "in its liquidity pools", "in its liquidity pools and programs"... */
function leftOut(h: HolderShare): string {
  if (h.basis === "distribution") return "in its liquidity pools";
  const { pools, programs } = h.leftKinds;
  return pools && programs ? "in its liquidity pools and programs" : programs ? "held by programs (burn, lock, vault or bridge addresses)" : "in its liquidity pools";
}

/** Grade of a holder share on the `top10_share` (n = 10) or `top40_share` (n = 40) thresholds: 0 ok, 1 warn, 2 danger. */
function holderGrade(pct: number, n: number): number {
  if (n > 10) return pct > T.top40Pct.warn ? 1 : 0;
  return pct > T.top10Pct.danger ? 2 : pct > T.top10Pct.warn ? 1 : 0;
}

/**
 * v1.4 (full depth): what CoinGecko's labelled holder list says, added to a share graded on the distribution when
 * the list grades the n largest wallets differently ("60% of the supply sits in burn, lock, vault or bridge
 * addresses (largest: "Streamflow Token Lock", 60%); the 10 largest wallets outside them hold 8%"). The grade stays
 * the distribution's, as at fast depth.
 */
function labelNote(d: HolderShare, l: HolderShare | null, n: number): string {
  if (!l || l.inconsistent || holderGrade(l.pct, n) === holderGrade(d.pct, n)) return "";
  const v = pctShort(l.pct);
  if (l.left < 0.005) return ` By CoinGecko's labelled holder list, the ${n} largest wallets outside pools and programs hold ${v}.`;
  const { pools, programs } = l.leftKinds;
  const PROGRAMS = "burn, lock, vault or bridge addresses";
  const where = pools && programs ? `in its liquidity pools and in ${PROGRAMS}` : programs ? `in ${PROGRAMS}` : "in its liquidity pools";
  const named = l.largestLeft ? ` (largest: "${l.largestLeft.label}", ${pctShort(l.largestLeft.pct)})` : "";
  return ` By CoinGecko's labelled holder list, ${pctShort(l.left)} of the supply sits ${where}${named}; the ${n} largest wallets outside them hold ${v}.`;
}

/** v1.4: CoinGecko's holder shares add up to more than the whole supply; nothing is graded on them. */
function inconsistentHolders(h: HolderShare): RichSignal {
  return sig(
    "top10_share",
    "info",
    "Holder data inconsistent",
    `CoinGecko's shares for the largest holders add up to ${pctShort(h.total)} of the supply, more than all of it, so concentration is not judged from them.`,
    null,
    h.basis === "holders" ? SRC.topHolders : SRC.info,
  );
}

/**
 * The 10 largest wallets outside pools: graded on the holder distribution less live pools at both depths (a full
 * verdict holds the fast signals at their fast severity), on the labelled list only when there is no distribution.
 * At full depth the detail adds what the labelled list says when it grades differently; `top_holders_labeled`
 * speaks for the list when it shows more concentration.
 */
export function top10Share(f: Facts): RichSignal | null {
  const d = distributionShare(f, T.topHolderSample);
  const h = d ?? listShare(f, T.topHolderSample);
  if (!h) return null;
  if (h.inconsistent) return inconsistentHolders(h);
  const v = pctShort(h.pct);
  const src = h.basis === "holders" ? SRC.topHolders : SRC.info;
  // Nothing worth naming was left out (a share that would print as 0%, or a figure that does not change).
  const plain = h.left < 0.005 || v === pctShort(clampPct(h.raw));
  const detail =
    (plain
      ? `The 10 largest wallets hold ${v} of the supply.`
      : h.basis === "distribution"
        ? `The 10 largest wallets hold ${pctShort(clampPct(h.raw))} of the supply; leaving out the ${pctShort(h.left)} ${leftOut(h)}, ${v}.`
        : `The 10 largest holders hold ${pctShort(clampPct(h.raw))} of the supply; leaving out the ${pctShort(h.left)} ${leftOut(h)}, the 10 largest wallets hold ${v}.`) +
    (d ? labelNote(d, listShare(f, T.topHolderSample), T.topHolderSample) : "");
  const headline = plain ? `Top 10 wallets hold ${v} of supply` : `Top 10 wallets outside pools hold ${v} of supply`;
  if (h.pct > T.top10Pct.danger) return sig("top10_share", "danger", "Concentrated supply", detail, v, src, headline);
  if (h.pct > T.top10Pct.warn) return sig("top10_share", "warn", "Top-heavy supply", detail, v, src, headline);
  return sig("top10_share", "ok", "Spread-out supply", detail, v, src);
}

/** v1.2 (full depth): the 40 largest wallets, pools and programs left out, hold nearly everything (graded as `top10_share`). */
export function top40Share(f: Facts): RichSignal | null {
  const d = distributionShare(f, 40);
  const h = d ?? listShare(f, 40);
  // Inconsistent holder data is said once, by top10_share.
  if (!h || h.inconsistent) return null;
  const v = pctShort(h.pct);
  const outside = h.basis === "holders" ? "outside pools and programs" : "outside its liquidity pools";
  const detail = `The 40 largest wallets ${outside} hold ${v} of the supply.${d ? labelNote(d, listShare(f, 40), 40) : ""}`;
  const src = h.basis === "holders" ? SRC.topHolders : SRC.info;
  if (h.pct > T.top40Pct.warn) return sig("top40_share", "warn", "Supply held by a few dozen wallets", detail, v, src, `Top 40 wallets hold ${v} of supply`);
  // v1.4 wording: a pass up to 80%, but "spread" only while the top 40 hold at most half (as shown).
  return sig("top40_share", "ok", shownPct(h.pct) > TOP40_MOST_PCT ? "Top 40 hold most of the supply" : "Supply spread beyond the top 40", detail, v, src);
}

/** `top40_share` pass title: above this share the top 40 "hold most of the supply". */
const TOP40_MOST_PCT = 50;

export function devShare(f: Facts): RichSignal | null {
  const pct = num(f.info?.developer_holding_percentage);
  if (pct === null) return null;
  const v = pctShort(pct);
  const detail = `The creator's wallet holds ${v} of the supply.`;
  if (pct > T.devPct.danger) return sig("dev_share", "danger", "Creator holds a large stake", detail, v, SRC.info, `Creator wallet holds ${v} of supply`);
  if (pct > T.devPct.warn) return sig("dev_share", "warn", "Creator holds a notable stake", detail, v, SRC.info, `Creator wallet holds ${v} of supply`);
  return sig("dev_share", "ok", "Small creator stake", detail, v, SRC.info);
}

export function sellPressure(f: Facts): RichSignal | null {
  const p = f.mainPool;
  if (!p) return null;
  // v1.2: graded on trade counts at both depths (same numbers, same grade); volume only adds context at full depth.
  const priceH1 = num(p.attrs.price_change_percentage?.h1);
  const tx = p.attrs.transactions?.h1;
  const buys = tx?.buys ?? 0;
  const sells = tx?.sells ?? 0;
  if (buys + sells < T.sellPressure.minTxH1) return null;
  const ratio = sells / Math.max(buys, 1);
  // v1.4: the value says what the text says ("Buys outnumbered sells 34 to 1" -> "34x", not "0x").
  const v = tradeBalanceValue(buys, sells);
  const what = tradeBalance(buys, sells);
  const buyVol = num(f.poolDetail?.buy_volume_usd?.h1);
  const sellVol = num(f.poolDetail?.sell_volume_usd?.h1);
  const volume =
    buyVol !== null && sellVol !== null && buyVol + sellVol >= T.sellPressure.minVolumeUsdH1
      ? ` By volume, ${usdShort(sellVol)} was sold and ${usdShort(buyVol)} bought.`
      : "";
  if (ratio > T.sellPressure.dangerRatio && priceH1 !== null && priceH1 <= T.sellPressure.dangerPriceChangeH1)
    return sig("sell_pressure", "danger", "Heavy selling", `${what} and the price fell ${pctShort(-priceH1)}.${volume}`, v, SRC.topPools, `Heavy selling: price down ${pctShort(-priceH1)} in an hour`);
  if (ratio > T.sellPressure.warnRatio)
    return sig("sell_pressure", "warn", "Heavy selling", `${what}.${volume}`, v, SRC.topPools, buys === 0 ? `${count(sells)} sells and no buys in the last hour` : `Sells outpace buys ${v} in the last hour`);
  const title = buys >= BALANCED * Math.max(sells, 1) ? "More buys than sells" : sells >= BALANCED * Math.max(buys, 1) ? "More sells than buys" : "Balanced trading";
  return sig("sell_pressure", "ok", title, `${what}.${volume}`, v, SRC.topPools);
}

/** Trade counts this far apart (either way) are no longer "about even". */
const BALANCED = 1.2;

/** "Sells outnumbered buys 2.5 to 1 in the last hour (250 sells, 100 buys)", or the buy-side / even version. */
export function tradeBalance(buys: number, sells: number): string {
  const counts = `(${count(buys)} buy${buys === 1 ? "" : "s"}, ${count(sells)} sell${sells === 1 ? "" : "s"})`;
  if (buys === 0) return `${count(sells)} sells and no buys in the last hour`;
  if (sells === 0) return `${count(buys)} buys and no sells in the last hour`;
  if (sells >= BALANCED * buys) return `Sells outnumbered buys ${ratioNum(sells / buys)} to 1 in the last hour ${counts}`;
  if (buys >= BALANCED * sells) return `Buys outnumbered sells ${ratioNum(buys / sells)} to 1 in the last hour ${counts}`;
  return `Buys and sells were about even in the last hour ${counts}`;
}

/** `sell_pressure` value, the ratio `tradeBalance` names: "2.5x" (sells per buy, or buys per sell), "no buys", "even". */
export function tradeBalanceValue(buys: number, sells: number): string {
  if (buys === 0) return "no buys";
  if (sells === 0) return "no sells";
  if (sells >= BALANCED * buys) return `${ratioNum(sells / buys)}x`;
  if (buys >= BALANCED * sells) return `${ratioNum(buys / sells)}x`;
  return "even";
}

/** 34, 2.5, 3: a ratio as `ratioShort` prints it, without the "x". */
function ratioNum(r: number): string {
  return ratioShort(r).slice(0, -1);
}

/** Whole count with thousands separators: 2,144. */
export function count(n: number): string {
  return Math.round(n).toLocaleString("en-US");
}

const DEX_NAMES: Record<string, string> = {
  pumpswap: "PumpSwap",
  "pump-fun": "pump.fun",
  orca: "Orca",
  raydium: "Raydium",
  "raydium-clmm": "Raydium CLMM",
  "raydium-cp-swap": "Raydium CPMM",
  "raydium-launchlab": "Raydium LaunchLab",
  meteora: "Meteora DLMM",
  "meteora-damm-v2": "Meteora DAMM v2",
  "meteora-dbc": "Meteora DBC",
  fluxbeam: "FluxBeam",
  "saros-amm": "Saros",
};

/** Human name of a CoinGecko dex id: "meteora-damm-v2" -> "Meteora DAMM v2". */
export function dexName(id: string): string {
  return DEX_NAMES[id] ?? id.split("-").map((w) => (w ? w[0]!.toUpperCase() + w.slice(1) : w)).join(" ");
}

export function fdvToLiquidity(f: Facts): RichSignal | null {
  const fdv = num(f.token.fdv_usd);
  if (fdv === null || fdv <= 0 || f.pools.length === 0) return null;
  // Liquidity that can be real across all pools: fake, drained and lopsided reserves left out.
  const liq = saneTotalUsd(f.pools, num(f.token.total_reserve_in_usd));
  const ratio = liq > 0 ? fdv / liq : Infinity;
  const huge = ratio > 10_000;
  const v = huge ? ">10000x" : ratioShort(ratio);
  const detail = huge
    ? "Fully diluted value is over 10,000 times the liquidity left in its pools."
    : `Fully diluted value is ${trim(ratio)} times the liquidity in its pools.`;
  if (ratio > T.fdvToLiquidity.danger) return sig("fdv_liquidity", "danger", "Valuation far above liquidity", detail, v, SRC.token, `FDV is ${v} the pool liquidity`);
  if (ratio > T.fdvToLiquidity.warn) return sig("fdv_liquidity", "warn", "Valuation far above liquidity", detail, v, SRC.token, `FDV is ${v} the pool liquidity`);
  // v1.4: 80x is not "in line"; between `inLine` and `warn` it is a note, neither a red flag nor a pass.
  if (ratio > T.fdvToLiquidity.inLine) return sig("fdv_liquidity", "info", "Valuation well above liquidity", detail, v, SRC.token);
  return sig("fdv_liquidity", "ok", "Valuation in line with liquidity", detail, v, SRC.token);
}

function trim(n: number): string {
  return n >= 10 ? count(n) : n.toFixed(1).replace(/\.0$/, "");
}

export function gtScore(f: Facts): RichSignal | null {
  const s = num(f.info?.gt_score);
  if (s === null) return null;
  const v = String(Math.round(s));
  const detail = `GeckoTerminal trust score is ${v} out of 100.`;
  if (s < T.gtScore.danger) return sig("gt_score", "danger", "Very low trust score", detail, v, SRC.info, `GeckoTerminal trust score is only ${v}/100`);
  if (s < T.gtScore.warn) return sig("gt_score", "warn", "Low trust score", detail, v, SRC.info, `Low GeckoTerminal trust score: ${v}/100`);
  // v1.2: a fair score is mostly pool age and filled-in metadata, which any new token can have; it is shown
  // (and counted as a check) only for established tokens.
  if (!isEstablished(f)) return null;
  // v1.4: titles follow the score (JUP's 90 is high, not fair); below `fair` it is a note, not a pass.
  // Banded on the score as shown, so a "75" never reads "Fair".
  const shown = Math.round(s);
  if (shown < T.gtScore.fair) return sig("gt_score", "info", "Low trust score", detail, v, SRC.info);
  return sig("gt_score", "ok", shown >= T.gtScore.high ? "High trust score" : "Fair trust score", detail, v, SRC.info);
}

/** v1.2 `bonding_curve` (replaces v1.0 `launchpad`, same fact): the token still trades on its launchpad curve. */
export function bondingCurve(f: Facts): RichSignal | null {
  if (!onBondingCurve(f)) return null;
  const lp = f.info?.launchpad_details ?? f.token.launchpad_details;
  const g = num(lp?.graduation_percentage);
  const v = g === null ? null : pctShort(Math.min(100, Math.max(0, g)));
  const detail = v === null
    ? "The token still trades on its launchpad bonding curve."
    : `The token still trades on its launchpad bonding curve, ${v} of the way to a DEX listing.`;
  return sig("bonding_curve", "info", "Still on a bonding curve", detail, v, SRC.info, "Still on a bonding curve");
}

export function exitCost(f: Facts): RichSignal | null {
  const p = f.mainPool;
  if (!p) return null;
  const i1000 = exitImpact(f, 1000);
  const i100 = exitImpact(f, 100);
  if (i1000 === null || i100 === null) return null;
  // v1.4: an impact that rounds to 0% is "under 0.01%", never "0% in price impact".
  const v = i1000 < MIN_IMPACT_PCT ? `<${MIN_IMPACT_PCT}%` : pctShort(i1000);
  const q = spreadExitLiqUsd(f);
  if (q !== null) {
    // v1.4: an established token whose liquidity is spread over pools; swaps route across them.
    const main1000 = exitImpactPct(p, 1000);
    const detail = `Split across its pools (about ${usdShort(q)} on the side sellers are paid from), selling $100 would cost ${aboutPct(i100)} in price impact, $1,000 ${aboutPct(i1000)}${main1000 !== null && main1000 > i1000 ? `; the largest pool alone, ${aboutPct(main1000)}` : ""}.`;
    const why = "Price impact is what you give up when you sell; swaps split a sale across a listed token's pools, so this is an estimate over all of them.";
    // An estimate over many pools of an established token: at most a warning, never a scam sign.
    if (i1000 > T.exitImpact1000Pct.warn) return { ...sig("exit_cost", "warn", "Noticeable exit cost", detail, v, SRC.topPools, `Selling $1,000 could move the price ~${v}`), why };
    return { ...sig("exit_cost", "ok", exitOkTitle(i1000), detail, v, SRC.topPools), why };
  }
  const detail = `Selling $100 would cost ${aboutPct(i100)} in price impact, $1,000 ${aboutPct(i1000)}.`;
  if (spreadLiquidityUsd(f) !== null && i1000 > T.exitImpact1000Pct.warn) {
    // Measured on one pool of a token whose liquidity is spread over many: an upper bound, never a scam sign.
    return {
      ...sig("exit_cost", "warn", "Noticeable exit cost", `${detail} That is for the largest pool alone; swaps split across its other pools usually cost less.`, v, SRC.topPools, `Selling $1,000 could move the price up to ~${v}`),
      why: "Price impact is what you give up when you sell; a listed token's liquidity is split across pools, so this is an upper bound.",
    };
  }
  if (i1000 > T.exitImpact1000Pct.danger) return sig("exit_cost", "danger", "Costly to sell", detail, v, SRC.topPools, `Selling $1,000 would move the price ~${v}`);
  if (i1000 > T.exitImpact1000Pct.warn) return sig("exit_cost", "warn", "Noticeable exit cost", detail, v, SRC.topPools, `Selling $1,000 would move the price ~${v}`);
  return sig("exit_cost", "ok", exitOkTitle(i1000), detail, v, SRC.topPools);
}

/** Smallest price impact (%) worth a number; below it the text says "under 0.01%". */
const MIN_IMPACT_PCT = 0.01;

/** `exit_cost` pass titles: "Cheap to exit" under this impact for $1,000 (as shown), "Moderate exit cost" from it. */
const CHEAP_EXIT_PCT = 1;

/** v1.4: title of an `exit_cost` pass, banded on the impact as shown (so a "1%" never reads "Cheap"). */
function exitOkTitle(i1000: number): string {
  return shownPct(i1000) < CHEAP_EXIT_PCT ? "Cheap to exit" : "Moderate exit cost";
}

/** A percentage as `pctShort` shows it, as a number: 0.996 -> 1, 19.6 -> 20. */
function shownPct(p: number): number {
  return Number(pctShort(p).slice(0, -1));
}

/** "about 1.2%", or "under 0.01%" for an impact that would round to 0%. */
function aboutPct(p: number): string {
  return p < MIN_IMPACT_PCT ? `under ${MIN_IMPACT_PCT}%` : `about ${pctShort(p)}`;
}

export function uniqueBuyers(f: Facts): RichSignal | null {
  // Same snapshot at both depths (the token's top_pools), so fast and full agree.
  const tx = f.mainPool?.attrs.transactions?.h24;
  const buys = tx?.buys ?? 0;
  const buyers = tx?.buyers ?? 0;
  if (buys < T.uniqueBuyers.minBuys24h) return null;
  const ratio = buyers / buys;
  if (ratio >= T.uniqueBuyers.warnRatio) return null;
  // v1.4 wording: buys per wallet as a count ("24/wallet"), not a bare ratio; no number when no wallet is reported.
  const v = buyers > 0 ? `${count(buys / buyers)}/wallet` : null;
  const wallets = `${count(buyers)} wallet${buyers === 1 ? "" : "s"}`;
  // v1.4: for established and issuer-backed tokens (capped to info) the text is neutral: aggregators and bots route
  // most of their trades, which is not wash trading.
  if (isEstablished(f) || isIssuerBacked(f))
    return sig("unique_buyers", "warn", "Many buys per wallet", `In its main pool, the ${count(buys)} buys in 24 hours came from ${wallets}; aggregators and bots route many trades.`, v, SRC.topPools, `${count(buys)} buys came from ${wallets}`);
  // A thousand wallets or more are not "only" a few, nor a "handful": the same fact in plain words.
  const many = buyers >= MANY_BUYERS;
  const from = many ? wallets : `only ${wallets}`;
  const s = sig(
    "unique_buyers",
    "warn",
    "Many buys per wallet",
    `In its main pool, ${count(buys)} buys in 24 hours came from ${from}, a sign of bot or wash trading.`,
    v,
    SRC.topPools,
    `${count(buys)} buys came from ${from}`,
  );
  return many ? { ...s, why: MANY_BUYERS_WHY } : s;
}

/** `unique_buyers`: from this many buying wallets the text drops "only" and the "handful of wallets" why. */
const MANY_BUYERS = 1_000;
const MANY_BUYERS_WHY = "Wallets that each buy many times are usually bots, and their trades can inflate the volume.";

// ---------------------------------------------------------------- full-depth signals (Analyst)

/**
 * v1.4 (full depth): the 10 largest private wallets by CoinGecko's labelled holder list, pools and programs left out,
 * and exchanges and treasuries too when one is among them. Emitted only when it adds to `top10_share`, which keeps
 * its fast grade on the holder distribution:
 * - the list shows more concentration than that grade (`warn` above 30%, `danger` above 50%): the list names who
 *   holds what (FUNNY: 29% by the distribution, 32% by the list);
 * - otherwise, an exchange or treasury is among the 10 largest wallets the list counts (`info` above 30%, else `ok`).
 * A list that only lowers the figure is said in `top10_share`'s detail instead.
 */
export function topHoldersLabeled(f: Facts): RichSignal | null {
  const h = listShare(f, T.topHolderSample);
  const d = distributionShare(f, T.topHolderSample);
  if (!h || h.inconsistent || d?.inconsistent) return null;
  const custody = h.holdings.slice(0, T.topHolderSample).filter((x) => x.kind === "custody").length;
  const others = h.holdings.filter((x) => x.kind !== "custody").slice(0, T.topHolderSample);
  const pct = clampPct(sum(others.map((x) => x.pct)) - h.unfound);
  const grade = holderGrade(pct, T.topHolderSample);
  const higher = d !== null && grade > holderGrade(d.pct, T.topHolderSample);
  if (custody === 0 && !higher) return null;
  const v = pctShort(pct);
  const one = custody === 1;
  const what = custody
    ? `${custody} of the 10 largest wallets outside pools and programs ${one ? "is an exchange or treasury" : "are exchanges or treasuries"}; leaving ${one ? "it" : "them"} out too, the 10 largest other wallets hold ${v}.`
    : `By CoinGecko's labelled holder list, the 10 largest wallets outside pools and programs hold ${v} of the supply.`;
  if (!higher) return sig("top_holders_labeled", pct > T.top10Pct.warn ? "info" : "ok", "Largest private wallets", what, v, SRC.topHolders);
  const detail = `${what} The holder distribution, less live pools, gives ${pctShort(d!.pct)}; the list names who holds what.`;
  const headline = `Top 10 private wallets hold ${v} of supply`;
  if (grade >= 2) return sig("top_holders_labeled", "danger", "Private wallets hold most of it", detail, v, SRC.topHolders, headline);
  return sig("top_holders_labeled", "warn", "Top-heavy private wallets", detail, v, SRC.topHolders, headline);
}

export function insiderPnl(f: Facts): RichSignal | null {
  const holders = f.topHolders?.data?.attributes?.holders;
  if (!holders?.length) return null;
  const top5 = [...holders].sort((a, b) => a.rank - b.rank).filter((h) => !isInfraLabel(h.label)).slice(0, 5);
  const withPnl = top5.filter((h) => num(h.unrealized_pnl_percentage) !== null);
  if (withPnl.length === 0) return null;
  const big = withPnl.filter((h) => (num(h.unrealized_pnl_percentage) ?? 0) >= T.insiderPnlPct.warn);
  const v = `${big.length}/${top5.length}`;
  if (big.length > 0) {
    // `best` is the largest gain, so it is "about" that much, never "or more".
    const best = Math.max(...big.map((h) => num(h.unrealized_pnl_percentage) ?? 0));
    const mult = ratioShort(1 + best / 100);
    const n = top5.length;
    if (big.length === 1)
      return sig("insider_pnl", "warn", "Early wallets sitting on big gains", `1 of the ${n} largest wallets is up about ${mult} and could sell into buyers.`, v, SRC.topHolders, `1 of the top ${n} wallets is up ${mult} on paper`);
    return sig(
      "insider_pnl",
      "warn",
      "Early wallets sitting on big gains",
      // "(the most, 20x)" next to "20x or more" would only repeat the line.
      `${big.length} of the ${n} largest wallets are up ${INSIDER_MULT} or more${mult === INSIDER_MULT ? "" : ` (the most, ${mult})`} and could sell into buyers.`,
      v,
      SRC.topHolders,
      `${big.length} of the top ${n} wallets are up ${INSIDER_MULT} or more on paper`,
    );
  }
  return sig("insider_pnl", "ok", "No outsized paper gains", `None of the ${top5.length} largest wallets is up ${INSIDER_MULT} or more.`, v, SRC.topHolders);
}

/** The `insider_pnl` line as a multiple: +1900% is "20x". */
const INSIDER_MULT = ratioShort(1 + T.insiderPnlPct.warn / 100);

export function earlyTradersExited(f: Facts): RichSignal | null {
  const traders = f.topTraders?.data?.attributes?.traders;
  if (!traders || traders.length < 3) return null;
  const top = traders.slice(0, 5);
  const exited = top.filter((t) => {
    const bal = num(t.token_balance);
    if (bal !== null) return bal <= 0;
    const bought = num(t.total_buy_token_amount);
    const sold = num(t.total_sell_token_amount);
    return bought !== null && sold !== null && bought > 0 && sold >= bought * 0.99;
  }).length;
  if (exited >= 3) return sig("early_traders_exited", "info", "Early traders cashed out", `${exited} of the ${top.length} most profitable traders have sold their whole position.`, `${exited}/${top.length}`, SRC.topTraders, `${exited} of the ${top.length} top traders already sold out`);
  // v1.4 wording: the pass counts who still holds, as its title and detail do.
  return sig("early_traders_exited", "ok", "Top traders still holding", `${top.length - exited} of the ${top.length} most profitable traders still hold the token.`, `${top.length - exited}/${top.length}`, SRC.topTraders);
}

export function largeSells(f: Facts): RichSignal | null {
  const trades = f.trades?.data;
  // Trades span all of the token's pools, so compare with its liquidity across pools.
  const reserve = Math.max(f.mainPool?.reserveUsd ?? 0, num(f.token.total_reserve_in_usd) ?? 0);
  // Below this the liquidity signal already says everything; percentages of ~$0 are meaningless.
  if (!trades || reserve < T.largeSellMinLiquidityUsd) return null;
  const threshold = (reserve * T.largeSellShareOfLiquidityPct.warn) / 100;
  const since = f.now - 24 * 3_600_000;
  const big = trades
    .map((t) => t.attributes)
    .filter((a) => a.kind === "sell" && Date.parse(a.block_timestamp) >= since && (num(a.volume_in_usd) ?? 0) > threshold);
  if (big.length === 0) return sig("large_sells", "ok", "No large dumps", `No single sell in the last 24 hours exceeded 5% of the token's liquidity.`, "0", SRC.trades);
  const max = Math.max(...big.map((a) => num(a.volume_in_usd) ?? 0));
  const share = (100 * max) / reserve;
  return sig(
    "large_sells",
    "warn",
    "Large sells",
    big.length === 1
      ? `1 sell in the last 24 hours exceeded 5% of the token's liquidity: ${usdShort(max)} (${pctShort(share)}).`
      : `${big.length} sells in the last 24 hours each exceeded 5% of the token's liquidity; the largest was ${usdShort(max)} (${pctShort(share)}).`,
    String(big.length),
    SRC.trades,
    `${big.length} large sell${big.length === 1 ? "" : "s"} in 24h, up to ${pctShort(share)} of liquidity`,
  );
}

export function liquidityRemoved(f: Facts): RichSignal | null {
  const events = f.liquidityEvents?.data;
  if (!events || !f.mainPool) return null;
  const reserve = Math.max(0, f.mainPool.reserveUsd);
  const since = f.now - 24 * 3_600_000;
  const removed = events
    .map((e) => e.attributes)
    .filter((a) => a.kind === "remove" && Date.parse(a.block_timestamp) >= since)
    .reduce((s, a) => s + (num(a.volume_in_usd) ?? 0), 0);
  if (removed <= 0) return sig("liquidity_removed", "ok", "No liquidity pulled", "No liquidity was withdrawn from the main pool in the last 24 hours.", "0%", SRC.liquidityEvents);
  const pct = (100 * removed) / (reserve + removed);
  const v = pctShort(pct);
  const detail = `${usdShort(removed)} of liquidity was withdrawn from the main pool in the last 24 hours, about ${v} of it.`;
  // v1.4: a few dollars taken from a pool that was already nearly empty is a note, never the headline ("77% of
  // pool liquidity withdrawn" was $2.41); `liquidity` grades what is left.
  if (removed < T.liquidityRemovedMinUsd)
    return sig("liquidity_removed", pct > T.liquidityRemovedPct.warn ? "info" : "ok", pct > T.liquidityRemovedPct.warn ? "Small liquidity withdrawal" : "Little liquidity withdrawn", detail, v, SRC.liquidityEvents);
  if (pct > T.liquidityRemovedPct.danger) return sig("liquidity_removed", "danger", "Liquidity pulled", detail, v, SRC.liquidityEvents, `${v} of pool liquidity withdrawn in 24h`);
  if (pct > T.liquidityRemovedPct.warn) return sig("liquidity_removed", "warn", "Liquidity withdrawn", detail, v, SRC.liquidityEvents, `${v} of pool liquidity withdrawn in 24h`);
  return sig("liquidity_removed", "ok", "Little liquidity withdrawn", detail, v, SRC.liquidityEvents);
}

/** Constant-product DEXes, whose LP tokens CoinGecko can report as locked or burned. */
const CONSTANT_PRODUCT_DEX = /^(raydium|raydium-cp.*|pumpswap|meteora-damm.*|fluxbeam|saros-amm)$/;

/**
 * The LP lock check applies (and the pool detail call is worth making): a constant-product main pool younger
 * than 7 days that a launchpad did not create (launchpads burn or lock the LP when they migrate a token).
 */
export function lpCheckApplies(f: Facts): boolean {
  const p = f.mainPool;
  if (!p || !CONSTANT_PRODUCT_DEX.test(p.dex)) return false;
  const lp = f.info?.launchpad_details ?? f.token.launchpad_details;
  if (lp?.completed === true || lp?.migrated_destination_pool_address) return false;
  const age = mainPoolAgeDays(f);
  return age !== null && age < T.lpUnlocked.maxPoolAgeDays;
}

/** v1.2 (full depth): a young constant-product pool whose LP tokens are mostly not locked or burned. */
export function lpUnlocked(f: Facts): RichSignal | null {
  const d = f.poolDetail;
  if (!d || !lpCheckApplies(f)) return null;
  const locked = num(d.locked_liquidity_percentage);
  if (locked === null) return null;
  const v = pctShort(Math.min(100, Math.max(0, locked)));
  // A share that rounds to 0% is none at all, not "only 0%... the rest".
  if (locked < T.lpUnlocked.warnBelowLockedPct && v === "0%")
    return sig("lp_unlocked", "warn", "Liquidity not locked", "None of the main pool's liquidity is locked or burned; all of it can be withdrawn at any time.", v, SRC.pool, "Pool liquidity is not locked");
  if (locked < T.lpUnlocked.warnBelowLockedPct)
    return sig("lp_unlocked", "warn", "Liquidity not locked", `Only ${v} of the main pool's liquidity is locked or burned; the rest can be withdrawn at any time.`, v, SRC.pool, `Only ${v} of pool liquidity is locked`);
  return sig("lp_unlocked", "ok", "Liquidity locked", `${v} of the main pool's liquidity is locked or burned.`, v, SRC.pool);
}

/** v1.2 (full depth): last hourly close far below the highest close of the last 7 days. */
export function drawdown(f: Facts): RichSignal | null {
  // Candles exist only for hours with trades, so the last 168 of a thinly traded token reach back weeks: keep the
  // last 7 days (timestamps are unix seconds), and say nothing when too few are left.
  const since = f.now - DRAWDOWN_SPAN_MS;
  const closes = f.closes?.filter(([t]) => t * 1000 >= since);
  if (isEstablished(f) || !closes || closes.length < 6) return null;
  // The first candle often opens at a launchpad or migration price; leave it out.
  const body = closes.slice(1).filter(([, c]) => c > 0);
  if (body.length < 5) return null;
  const peak = body.reduce((a, b) => (b[1] > a[1] ? b : a));
  const last = body[body.length - 1]!;
  const fall = 100 * (1 - last[1] / peak[1]);
  // v1.4: at the peak (or a fall that rounds to 0%) there is nothing "below" to report, nor "0 minutes earlier".
  if (last === peak || fall < 0.005)
    return sig("drawdown", "ok", "At its 7-day peak", "The price is at its highest close of the last 7 days.", "0%", SRC.tokenOhlcv);
  const v = `-${pctShort(fall)}`;
  const when = humanAge(Math.max(0, last[0] - peak[0]) * 1000);
  const detail = `The price is ${pctShort(fall)} below its peak of the last 7 days, reached ${when} earlier.`;
  if (fall >= T.drawdownPct.danger) return sig("drawdown", "danger", "Collapsed from its peak", detail, v, SRC.tokenOhlcv, `Price ${pctShort(fall)} below its 7-day peak`);
  if (fall >= T.drawdownPct.warn) return sig("drawdown", "warn", "Far below its peak", detail, v, SRC.tokenOhlcv, `Price ${pctShort(fall)} below its 7-day peak`);
  // v1.4 wording (severity unchanged): a 60% fall is a pass below the warn line, never "holding up".
  const shown = shownPct(fall);
  const title = shown < DRAWDOWN_NEAR_PCT ? "Near its 7-day peak" : shown < DRAWDOWN_WELL_BELOW_PCT ? "Below its 7-day peak" : "Well below its 7-day peak";
  return sig("drawdown", "ok", title, detail, v, SRC.tokenOhlcv);
}

/** `drawdown` pass titles: under 20% "near" the peak, 20–50% "below", 50% up to the warn line "well below". */
const DRAWDOWN_NEAR_PCT = 20;
const DRAWDOWN_WELL_BELOW_PCT = 50;
/** `drawdown` looks at the closes of the last 7 days. */
const DRAWDOWN_SPAN_MS = 7 * 86_400_000;

export function holdersTrend(f: Facts): RichSignal | null {
  const list = f.holdersChart?.data?.attributes?.token_holders_list;
  if (!list || list.length < 2) return null;
  const pts = list
    .map(([t, c]) => [Date.parse(t), Number(c)] as const)
    .filter(([t, c]) => Number.isFinite(t) && Number.isFinite(c) && c > 0)
    .sort((a, b) => a[0] - b[0]);
  if (pts.length < 2) return null;
  const last = pts[pts.length - 1]!;
  const first = pts[0]!;
  // Point closest to 24 h before the latest one.
  let prev = first;
  for (const p of pts) if (Math.abs(p[0] - (last[0] - 86_400_000)) < Math.abs(prev[0] - (last[0] - 86_400_000))) prev = p;
  if (prev === last) prev = pts[pts.length - 2]!;
  const ch24 = (100 * (last[1] - prev[1])) / prev[1];
  const ch7 = (100 * (last[1] - first[1])) / first[1];
  const signed = (n: number) => `${n >= 0 ? "+" : ""}${pctShort(n)}`;
  // v1.4: a fast fall is a danger only while the price falls too (or its change is unknown). Holders who sell out
  // move the price; a count that drops while the price holds is dust and bot wallets churning (backtest: young
  // tokens trading both ways lost 14–17% of holders in a day at +17% and −2%, dead ones 44–100% as the price
  // collapsed). A pool that barely traded reports a flat 0%: its change counts as unknown.
  const tx = f.mainPool?.attrs.transactions?.h24;
  const vol = num(f.mainPool?.attrs.volume_usd?.h24);
  const traded = (tx?.buys ?? 0) + (tx?.sells ?? 0) >= T.holdersTrend24hPct.priceHeldMinTxH24 || (vol ?? 0) >= T.holdersTrend24hPct.priceHeldMinVolumeUsdH24;
  const pc = [basePriceChange(f, "h24"), basePriceChange(f, "h6")].filter((x): x is number => x !== null);
  const priceHeld = traded && pc.length > 0 && Math.min(...pc) > T.holdersTrend24hPct.dangerNeedsPriceChangePct;
  if (ch24 <= T.holdersTrend24hPct.danger && !priceHeld)
    return sig("holders_trend", "danger", "Holders leaving fast", `Holder count fell ${pctShort(-ch24)} in 24 hours.`, signed(ch24), SRC.holdersChart, `Holder count fell ${pctShort(-ch24)} in 24 hours`);
  if (ch24 <= T.holdersTrend24hPct.danger)
    return sig("holders_trend", "warn", "Holders leaving", `Holder count fell ${pctShort(-ch24)} in 24 hours while the price held.`, signed(ch24), SRC.holdersChart, `Holder count fell ${pctShort(-ch24)} in 24 hours`);
  if (ch24 <= T.holdersTrend24hPct.warn)
    return sig("holders_trend", "warn", "Holders leaving", `Holder count fell ${pctShort(-ch24)} in 24 hours.`, signed(ch24), SRC.holdersChart, `Holder count fell ${pctShort(-ch24)} in 24 hours`);
  // The pass title follows the change over the whole span as shown: a 10% fall over a week is not "stable", nor is
  // +0.02% "growing".
  const span = spanDays(last[0] - first[0]);
  const shown = Math.sign(ch7) * shownPct(Math.abs(ch7));
  if (shown === 0) return sig("holders_trend", "ok", "Holders stable", `Holder count was unchanged over ${span}.`, "0%", SRC.holdersChart);
  const title =
    shown >= HOLDERS_GROWING_PCT ? "Holders growing" : shown <= HOLDERS_FALLEN_PCT ? "Holders declining" : shown <= HOLDERS_DECLINING_PCT ? "Holders slowly declining" : "Holders stable";
  return sig("holders_trend", "ok", title, `Holder count ${ch7 >= 0 ? "rose" : "fell"} ${pctShort(Math.abs(ch7))} over ${span}.`, signed(ch7), SRC.holdersChart);
}

/**
 * `holders_trend` pass titles, on the change over the whole span: "growing" from +1%, "slowly declining" from -2%
 * down, and plain "declining" from -20% down (a token that lost a fifth of its holders earlier in the span and then
 * flattened passes on its last 24 hours, but that fall was not slow).
 */
const HOLDERS_GROWING_PCT = 1;
const HOLDERS_DECLINING_PCT = -2;
const HOLDERS_FALLEN_PCT = -20;

function spanDays(ms: number): string {
  const d = Math.max(1, Math.round(ms / 86_400_000));
  return `${d} day${d === 1 ? "" : "s"}`;
}

/**
 * Read only the fast facts (token with top pools and composition, info, coin record) plus `lookalike` when it is
 * known, so a full verdict always contains the fast signals with the same severities (`top10_share` stays graded
 * on the holder distribution at full depth; the labelled holder list only adds to its detail and to
 * `top_holders_labeled`).
 */
export const FAST_SIGNALS = [
  mintAuthority,
  freezeAuthority,
  honeypot,
  liquidity,
  fakeLiquidity,
  poolAge,
  priceSpike,
  priceCrash,
  top10Share,
  devShare,
  sellPressure,
  fewSellers,
  fdvToLiquidity,
  gtScore,
  bondingCurve,
  exitCost,
  uniqueBuyers,
  impersonation,
  borrowedName,
];

export const FULL_SIGNALS = [holdersTrend, topHoldersLabeled, insiderPnl, earlyTradersExited, largeSells, liquidityRemoved, lpUnlocked, drawdown, top40Share];
