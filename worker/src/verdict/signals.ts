import type {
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
import { sellImpactPct, type PoolView } from "./pools";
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
}

/** Starting thresholds from PLAN.md section 6, calibrated on recorded fixtures (see README). */
export const T = {
  liquidityUsd: { warn: 50_000, danger: 10_000 },
  poolAgeHours: { warn: 24, danger: 1 },
  // 24h price change of a not-established token; pumps this steep on young pools usually reverse.
  priceSpikeH24Pct: { warn: 300 },
  top10Pct: { warn: 30, danger: 50 },
  devPct: { warn: 10, danger: 20 },
  sellPressure: { warnRatio: 2, dangerRatio: 4, dangerPriceChangeH1: -30, minTxH1: 20, minVolumeUsdH1: 1_000 },
  fdvToLiquidity: { warn: 100, danger: 500 },
  // GeckoTerminal gives brand-new tokens a default score of ~19.7, so "< 20" would flag missing data, not evidence.
  gtScore: { warn: 40, danger: 15 },
  exitImpact1000Pct: { warn: 5, danger: 20 },
  uniqueBuyers: { warnRatio: 0.2, minBuys24h: 50 },
  // Holder counts jitter by a few tenths of a percent; only a real decline is a warning.
  holdersTrend24hPct: { warn: -2, danger: -10 },
  insiderPnlPct: { warn: 1_900 }, // +1900% = position worth 20x its cost
  largeSellShareOfLiquidityPct: { warn: 5 },
  largeSellMinLiquidityUsd: 1_000,
  liquidityRemovedPct: { warn: 10, danger: 30 },
  topHolderSample: 10,
} as const;

/** Contract v1.1 "established": main pool at least this old and this deep (when not listed or verified). */
export const ESTABLISHED_POOL = { minAgeDays: 180, minReserveUsd: 1_000_000 } as const;

/** CoinGecko lists it (coin id) or GeckoTerminal verified it. */
export function isListed(f: Facts): boolean {
  return f.info?.gt_verified === true || !!(f.info?.coingecko_coin_id ?? f.token.coingecko_coin_id);
}

/**
 * Issuer-backed tokens (stablecoins, wrapped and liquid-staking assets) keep mint and freeze authority on
 * purpose. Only tokens that CoinGecko both lists and GeckoTerminal verifies count: a coin id alone is too
 * easy for a scam to obtain to excuse a live mint authority.
 */
export function isIssuerBacked(f: Facts): boolean {
  return f.info?.gt_verified === true && !!(f.info?.coingecko_coin_id ?? f.token.coingecko_coin_id);
}

/** Contract v1.1: CoinGecko-listed, or `gtVerified`, or a main pool older than 180 days holding at least $1M. */
export function isEstablished(f: Facts): boolean {
  if (isListed(f)) return true;
  const p = f.mainPool;
  const created = p?.createdAt ? Date.parse(p.createdAt) : NaN;
  return (
    !!p &&
    Number.isFinite(created) &&
    f.now - created >= ESTABLISHED_POOL.minAgeDays * 86_400_000 &&
    p.reserveUsd >= ESTABLISHED_POOL.minReserveUsd
  );
}

/**
 * Liquidity of an established token spread across many pools: the total reserve when it is at least
 * twice the main pool's. Swaps route across all pools, so the main pool alone understates the exit.
 * Only for established tokens: an unlisted token's total can include fake-reserve pools.
 */
export function spreadLiquidityUsd(f: Facts): number | null {
  if (!f.mainPool || !isEstablished(f)) return null;
  const total = num(f.token.total_reserve_in_usd);
  return total !== null && total >= 2 * f.mainPool.reserveUsd ? total : null;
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
} as const;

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

export function liquidity(f: Facts): RichSignal | null {
  const p = f.mainPool;
  if (!p) {
    const total = num(f.token.total_reserve_in_usd);
    if (f.pools.length === 0 || total === null) return null;
    // Only lopsided pools are listed; fall back to the token's total reserve.
    return grade(total, `Its pools hold ${usdShort(total)} of this token in total.`, "its pools");
  }
  const spread = spreadLiquidityUsd(f);
  if (spread !== null) {
    return grade(spread, `Its pools hold ${usdShort(spread)} in total; the largest one holds ${usdShort(p.reserveUsd)}.`, "its pools");
  }
  const impact = sellImpactPct(p.tokenLiqUsd, 1000);
  const tail = impact !== null && impact >= T.exitImpact1000Pct.warn ? `; a $1,000 sell would move the price by about ${pctShort(impact)}` : "";
  return grade(p.reserveUsd, `The main pool holds ${usdShort(p.reserveUsd)}${tail}.`, "the main pool");

  function grade(usd: number, detail: string, where: string): RichSignal {
    const v = usdShort(usd);
    if (usd < T.liquidityUsd.danger) return sig("liquidity", "danger", "Thin liquidity", detail, v, SRC.topPools, `Thin liquidity: only ${v} in ${where}`);
    if (usd < T.liquidityUsd.warn) return sig("liquidity", "warn", "Modest liquidity", detail, v, SRC.topPools, `Modest liquidity: ${v} in ${where}`);
    return sig("liquidity", "ok", "Deep liquidity", detail, v, SRC.topPools);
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
  return sig("pool_age", "ok", "Established pool", `The main pool was created ${human} ago.`, v, SRC.topPools);
}

/** v1.1: a not-established token whose price multiplied within 24 hours. */
export function priceSpike(f: Facts): RichSignal | null {
  if (isEstablished(f)) return null;
  const ch = num(f.mainPool?.attrs.price_change_percentage?.h24);
  if (ch == null || ch < T.priceSpikeH24Pct.warn) return null;
  const v = `+${Math.round(ch).toLocaleString("en-US")}%`;
  return sig("price_spike", "warn", "Price spike", `The price rose ${v} in 24 hours.`, v, SRC.topPools, `Price up ${v} in 24 hours`);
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

export function top10Share(f: Facts): RichSignal | null {
  const pct = num(f.info?.holders?.distribution_percentage?.top_10);
  if (pct === null) return null;
  const v = pctShort(pct);
  const detail = `The 10 largest wallets hold ${v} of the supply.`;
  if (pct > T.top10Pct.danger) return sig("top10_share", "danger", "Concentrated supply", detail, v, SRC.info, `Top 10 wallets hold ${v} of supply`);
  if (pct > T.top10Pct.warn) return sig("top10_share", "warn", "Top-heavy supply", detail, v, SRC.info, `Top 10 wallets hold ${v} of supply`);
  return sig("top10_share", "ok", "Spread-out supply", detail, v, SRC.info);
}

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
  const priceH1 = num(f.poolDetail?.price_change_percentage?.h1 ?? p.attrs.price_change_percentage?.h1);
  let ratio: number | null = null;
  let basis = "";
  let source: string = SRC.topPools;
  const buyVol = num(f.poolDetail?.buy_volume_usd?.h1);
  const sellVol = num(f.poolDetail?.sell_volume_usd?.h1);
  if (buyVol !== null && sellVol !== null && buyVol + sellVol >= T.sellPressure.minVolumeUsdH1) {
    ratio = sellVol / Math.max(buyVol, 1);
    basis = "Sell volume";
    source = SRC.pool;
  } else {
    const tx = (f.poolDetail?.transactions ?? p.attrs.transactions)?.h1;
    const buys = tx?.buys ?? 0;
    const sells = tx?.sells ?? 0;
    if (buys + sells < T.sellPressure.minTxH1) return null;
    ratio = sells / Math.max(buys, 1);
    basis = "Sells";
  }
  const v = ratioShort(ratio);
  const what = basis === "Sells" ? `Sells outnumbered buys ${ratio.toFixed(1)} to 1 in the last hour` : `Sell volume was ${ratio.toFixed(1)} times buy volume in the last hour`;
  if (ratio > T.sellPressure.dangerRatio && priceH1 !== null && priceH1 <= T.sellPressure.dangerPriceChangeH1)
    return sig("sell_pressure", "danger", "Heavy selling", `${what} and the price fell ${pctShort(-priceH1)}.`, v, source, `Heavy selling: price down ${pctShort(-priceH1)} in an hour`);
  if (ratio > T.sellPressure.warnRatio) return sig("sell_pressure", "warn", "Heavy selling", `${what}.`, v, source, `Sells outpace buys ${ratioShort(ratio)} in the last hour`);
  return sig("sell_pressure", "ok", "Balanced trading", `${what}.`, v, source);
}

export function fdvToLiquidity(f: Facts): RichSignal | null {
  const fdv = num(f.token.fdv_usd);
  const liq = num(f.token.total_reserve_in_usd);
  if (fdv === null || liq === null || liq <= 0 || fdv <= 0) return null;
  const ratio = fdv / liq;
  const huge = ratio > 10_000;
  const v = huge ? ">10000x" : ratioShort(ratio);
  const detail = huge
    ? "Fully diluted value is over 10,000 times the liquidity left in its pools."
    : `Fully diluted value is ${trim(ratio)} times the liquidity in its pools.`;
  if (ratio > T.fdvToLiquidity.danger) return sig("fdv_liquidity", "danger", "Valuation far above liquidity", detail, v, SRC.token, `FDV is ${v} the pool liquidity`);
  if (ratio > T.fdvToLiquidity.warn) return sig("fdv_liquidity", "warn", "Valuation far above liquidity", detail, v, SRC.token, `FDV is ${v} the pool liquidity`);
  return sig("fdv_liquidity", "ok", "Valuation in line with liquidity", detail, v, SRC.token);
}

function trim(n: number): string {
  return n >= 10 ? n.toFixed(0) : n.toFixed(1).replace(/\.0$/, "");
}

export function gtScore(f: Facts): RichSignal | null {
  const s = num(f.info?.gt_score);
  if (s === null) return null;
  const v = String(Math.round(s));
  const detail = `GeckoTerminal trust score is ${v} out of 100.`;
  if (s < T.gtScore.danger) return sig("gt_score", "danger", "Very low trust score", detail, v, SRC.info, `GeckoTerminal trust score is only ${v}/100`);
  if (s < T.gtScore.warn) return sig("gt_score", "warn", "Low trust score", detail, v, SRC.info, `Low GeckoTerminal trust score: ${v}/100`);
  return sig("gt_score", "ok", "Fair trust score", detail, v, SRC.info);
}

export function launchpad(f: Facts): RichSignal | null {
  const lp = f.info?.launchpad_details ?? f.token.launchpad_details;
  if (!lp || lp.completed !== false) return null;
  const g = num(lp.graduation_percentage);
  const v = g === null ? null : pctShort(Math.min(100, Math.max(0, g)));
  const detail = v === null
    ? "The token still trades on its launchpad bonding curve."
    : `The token still trades on its launchpad bonding curve, ${v} of the way to a DEX listing.`;
  return sig("launchpad", "info", "Still on the launchpad", detail, v, SRC.info, "Still trading on its launchpad bonding curve");
}

export function exitCost(f: Facts): RichSignal | null {
  const p = f.mainPool;
  if (!p) return null;
  const i1000 = sellImpactPct(p.tokenLiqUsd, 1000);
  const i100 = sellImpactPct(p.tokenLiqUsd, 100);
  if (i1000 === null || i100 === null) return null;
  const v = pctShort(i1000);
  const detail = `Selling $100 would cost about ${pctShort(i100)} in price impact, $1,000 about ${v}.`;
  if (spreadLiquidityUsd(f) !== null && i1000 > T.exitImpact1000Pct.warn) {
    // Measured on one pool of a token whose liquidity is spread over many: an upper bound, never a scam sign.
    return {
      ...sig("exit_cost", "warn", "Noticeable exit cost", `${detail} That is for the largest pool alone; swaps split across its other pools usually cost less.`, v, SRC.topPools, `Selling $1,000 could move the price up to ~${v}`),
      why: "Price impact is what you give up when you sell; a listed token's liquidity is split across pools, so this is an upper bound.",
    };
  }
  if (i1000 > T.exitImpact1000Pct.danger) return sig("exit_cost", "danger", "Costly to sell", detail, v, SRC.topPools, `Selling $1,000 would move the price ~${v}`);
  if (i1000 > T.exitImpact1000Pct.warn) return sig("exit_cost", "warn", "Noticeable exit cost", detail, v, SRC.topPools, `Selling $1,000 would move the price ~${v}`);
  return sig("exit_cost", "ok", "Cheap to exit", detail, v, SRC.topPools);
}

export function uniqueBuyers(f: Facts): RichSignal | null {
  const tx = (f.poolDetail?.transactions ?? f.mainPool?.attrs.transactions)?.h24;
  const buys = tx?.buys ?? 0;
  const buyers = tx?.buyers ?? 0;
  if (buys < T.uniqueBuyers.minBuys24h) return null;
  const ratio = buyers / buys;
  if (ratio >= T.uniqueBuyers.warnRatio) return null;
  const v = ratio.toFixed(2);
  return sig(
    "unique_buyers",
    "warn",
    "Few distinct buyers",
    `${buys} buys in 24 hours came from only ${buyers} wallets, a sign of bot or wash trading.`,
    v,
    SRC.pool,
    `${buys} buys came from only ${buyers} wallets`,
  );
}

// ---------------------------------------------------------------- full-depth signals (Analyst)

const INFRA_LABEL = /(\bLP\b|pool|amm|vault|authority|exchange|cex|binance|coinbase|okx|bybit|kraken|kucoin|gate\.io|mexc|bitget|htx|raydium|orca|meteora|pump|jupiter|bridge|wormhole|burn|lock|treasury|program|bonding)/i;

export function isInfraLabel(label: string | null | undefined): boolean {
  return !!label && INFRA_LABEL.test(label);
}

/** Share held by the 10 largest wallets that are not pools, exchanges or other labeled infrastructure. */
export function adjustedTop10(f: Facts): { pct: number; infraInTop10: number } | null {
  const holders = f.topHolders?.data?.attributes?.holders;
  if (!holders?.length) return null;
  const sorted = [...holders].sort((a, b) => a.rank - b.rank);
  const infraInTop10 = sorted.slice(0, 10).filter((h) => isInfraLabel(h.label)).length;
  const pct = sorted
    .filter((h) => !isInfraLabel(h.label))
    .slice(0, T.topHolderSample)
    .reduce((s, h) => s + (num(h.percentage) ?? 0), 0);
  return { pct, infraInTop10 };
}

export function topHoldersLabeled(f: Facts): RichSignal | null {
  const adj = adjustedTop10(f);
  if (!adj) return null;
  const v = pctShort(adj.pct);
  const detail = adj.infraInTop10 > 0
    ? `${adj.infraInTop10} of the 10 largest holders ${adj.infraInTop10 === 1 ? "is a pool, exchange or program" : "are pools, exchanges or programs"}; the 10 largest other wallets hold ${v}.`
    : `None of the 10 largest holders is a known pool or exchange; together they hold ${v}.`;
  // Refines top10_share (the engine re-grades it from this number); never a second warning for the same fact.
  return sig("top_holders_labeled", adj.pct > T.top10Pct.warn ? "info" : "ok", "Largest private wallets", detail, v, SRC.topHolders);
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
    const best = Math.max(...big.map((h) => num(h.unrealized_pnl_percentage) ?? 0));
    const mult = ratioShort(1 + best / 100);
    return sig("insider_pnl", "warn", "Early wallets sitting on big gains", `${big.length} of the 5 largest wallets are up ${mult} or more and could sell into buyers.`, v, SRC.topHolders, `${big.length} of the top 5 wallets are up ${mult}+ on paper`);
  }
  return sig("insider_pnl", "ok", "No outsized paper gains", "None of the 5 largest wallets is up 20x or more.", v, SRC.topHolders);
}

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
  const v = `${exited}/${top.length}`;
  if (exited >= 3) return sig("early_traders_exited", "info", "Early traders cashed out", `${exited} of the ${top.length} most profitable traders have sold their whole position.`, v, SRC.topTraders, `${exited} of the ${top.length} top traders already sold out`);
  return sig("early_traders_exited", "ok", "Top traders still holding", `${top.length - exited} of the ${top.length} most profitable traders still hold the token.`, v, SRC.topTraders);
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
    `${big.length} sell${big.length === 1 ? "" : "s"} in the last 24 hours each exceeded 5% of the token's liquidity; the largest was ${usdShort(max)} (${pctShort(share)}).`,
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
  if (pct > T.liquidityRemovedPct.danger) return sig("liquidity_removed", "danger", "Liquidity pulled", detail, v, SRC.liquidityEvents, `${v} of pool liquidity withdrawn in 24h`);
  if (pct > T.liquidityRemovedPct.warn) return sig("liquidity_removed", "warn", "Liquidity withdrawn", detail, v, SRC.liquidityEvents, `${v} of pool liquidity withdrawn in 24h`);
  return sig("liquidity_removed", "ok", "Little liquidity withdrawn", detail, v, SRC.liquidityEvents);
}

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
  if (ch24 <= T.holdersTrend24hPct.danger)
    return sig("holders_trend", "danger", "Holders leaving fast", `Holder count fell ${pctShort(-ch24)} in 24 hours.`, signed(ch24), SRC.holdersChart, `Holder count fell ${pctShort(-ch24)} in 24 hours`);
  if (ch24 <= T.holdersTrend24hPct.warn)
    return sig("holders_trend", "warn", "Holders leaving", `Holder count fell ${pctShort(-ch24)} in 24 hours.`, signed(ch24), SRC.holdersChart, `Holder count fell ${pctShort(-ch24)} in 24 hours`);
  const word = ch7 >= 0 ? "rose" : "fell";
  return sig("holders_trend", "ok", ch7 >= 0 ? "Holders growing" : "Holders stable", `Holder count ${word} ${pctShort(Math.abs(ch7))} over ${spanDays(last[0] - first[0])}.`, signed(ch7), SRC.holdersChart);
}

function spanDays(ms: number): string {
  const d = Math.max(1, Math.round(ms / 86_400_000));
  return `${d} day${d === 1 ? "" : "s"}`;
}

export const FAST_SIGNALS = [
  mintAuthority,
  freezeAuthority,
  honeypot,
  liquidity,
  poolAge,
  priceSpike,
  top10Share,
  devShare,
  sellPressure,
  fdvToLiquidity,
  gtScore,
  launchpad,
  exitCost,
  uniqueBuyers,
];

export const FULL_SIGNALS = [holdersTrend, topHoldersLabeled, insiderPnl, earlyTradersExited, largeSells, liquidityRemoved];
