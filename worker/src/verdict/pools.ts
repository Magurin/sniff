import { idToAddress, isPool, type PoolAttributes, type TokenResponse } from "../coingecko/types";
import { num } from "../lib/num";

export interface PoolView {
  address: string;
  name: string;
  dex: string;
  createdAt: string | null;
  /**
   * USD the pool holds: CoinGecko's `reserve_in_usd`, or the sum of its two sides when that sum is far below the
   * reported reserve (see `drained`).
   */
  reserveUsd: number;
  /**
   * USD the pool can really pay out to sellers (see `realReserveUsd`): with known composition, at most twice its
   * other (SOL/USDC) side, so a reserve that is nearly all token (stale, lopsided or fake) does not count as
   * liquidity. This is what `market.liquidityUsd`, the liquidity grade and main-pool selection use.
   */
  liquidityUsd: number;
  /** Which side of the pair is the token we are judging. */
  tokenSide: "base" | "quote";
  /** USD value of the judged token's side of the pool (from include_composition). */
  tokenLiqUsd: number;
  otherLiqUsd: number | null;
  /** Mint on the other side of the pair (SOL, USDC...), or null when CoinGecko does not say. */
  otherMint: string | null;
  /**
   * USD that selling the token runs into (see `sellImpactPct`): the other (SOL/USDC) side of a DEX pool; on a
   * bonding curve, which prices over virtual reserves, the token's side as reported.
   */
  exitLiqUsd: number;
  /**
   * The pool's two sides together hold under STALE_RESERVE_RATIO of the reported `reserve_in_usd`: its vaults
   * were emptied and the reserve figure is out of date. `reserveUsd` then is what the vaults hold.
   */
  drained: boolean;
  /** Composition is wildly lopsided (fake reserve). Excluded from main-pool selection. */
  anomalous: boolean;
  /**
   * v1.2: the judged token's own side is the one that cannot be real (it claims a reserve the other side and the
   * trading do not back). The pool says nothing about real liquidity and points to a priced-up scam token.
   */
  fake: boolean;
  /** Tokens of the judged mint held by the pool (from include_composition), or null. */
  tokenBalance: number | null;
  /** Launchpad bonding curve (virtual reserves). */
  bondingCurve: boolean;
  attrs: PoolAttributes;
}

/** Bonding-curve venues report virtual reserves, so lopsided composition is normal there. */
export const LAUNCHPAD_DEX = /pump-fun|launchlab|dbc|moonshot|boop|launchpad|bonk-fun|believe|heaven/i;

/** Minimum ratio between the two sides of a pool's composition before it is treated as anomalous. */
export const MIN_SIDE_RATIO = 0.02;
/** Fake-reserve pools claim a large side; a drained pool (both sides ~0) is real and must stay visible. */
export const ANOMALY_MIN_SIDE_USD = 10_000;

/**
 * v1.2 fake reserve, judged token's side: at least this much USD on the token's side with (a) almost nothing on the
 * other side, or (b) a reserve in the hundreds of millions that is nearly all token and barely trades
 * (concentrated-liquidity pools priced up by their creator: $0.1B–1.8B "reserves" with a few million in volume).
 */
/**
 * Both sides of a pool together below this share of `reserve_in_usd` mean the reserve figure is stale. Seen on
 * PumpSwap pools whose liquidity was withdrawn: `reserve_in_usd` kept the pre-withdrawal value ($13k–90k)
 * while composition, and the vaults on chain, held a few thousand lamports.
 */
export const STALE_RESERVE_RATIO = 0.1;

export const FAKE = { minTokenSideUsd: 100_000, maxOtherSideRatio: MIN_SIDE_RATIO, hugeReserveUsd: 100_000_000, hugeTokenShare: 0.9, hugeMaxVolumeShare: 0.01 } as const;

export function poolView(
  p: { id?: string; attributes: PoolAttributes; relationships?: { base_token?: { data?: { id: string } }; quote_token?: { data?: { id: string } }; dex?: { data?: { id: string } } } },
  mint: string,
): PoolView {
  const a = p.attributes;
  const baseAddr = idToAddress(p.relationships?.base_token?.data?.id);
  const quoteAddr = idToAddress(p.relationships?.quote_token?.data?.id);
  const tokenSide: "base" | "quote" = quoteAddr === mint && baseAddr !== mint ? "quote" : "base";
  const reportedReserveUsd = num(a.reserve_in_usd) ?? 0;
  const baseLiq = num(a.base_token_liquidity_usd);
  const quoteLiq = num(a.quote_token_liquidity_usd);
  const tokenLiq = tokenSide === "base" ? baseLiq : quoteLiq;
  const otherLiq = tokenSide === "base" ? quoteLiq : baseLiq;
  const dex = p.relationships?.dex?.data?.id ?? "unknown";
  const bondingCurve = LAUNCHPAD_DEX.test(dex) || a.launchpad_details?.completed === false;
  const sidesUsd = baseLiq !== null && quoteLiq !== null ? Math.max(0, baseLiq) + Math.max(0, quoteLiq) : null;
  const drained = !bondingCurve && sidesUsd !== null && reportedReserveUsd > 0 && sidesUsd < STALE_RESERVE_RATIO * reportedReserveUsd;
  const reserveUsd = drained ? sidesUsd : reportedReserveUsd;
  let anomalous = false;
  let fake = false;
  if (baseLiq !== null && quoteLiq !== null && !bondingCurve) {
    const hi = Math.max(baseLiq, quoteLiq);
    const lo = Math.min(baseLiq, quoteLiq);
    anomalous = hi >= ANOMALY_MIN_SIDE_USD && lo / hi < MIN_SIDE_RATIO;
    const t = tokenLiq ?? 0;
    const o = otherLiq ?? 0;
    const vol = num(a.volume_usd?.h24) ?? 0;
    fake =
      t >= FAKE.minTokenSideUsd &&
      (o / t < FAKE.maxOtherSideRatio ||
        (reserveUsd >= FAKE.hugeReserveUsd && t / reserveUsd >= FAKE.hugeTokenShare && vol < FAKE.hugeMaxVolumeShare * reserveUsd));
    // A fake pool is never a pool to judge the token by.
    anomalous ||= fake;
  }
  const tokenBalance = num(tokenSide === "base" ? a.base_token_balance : a.quote_token_balance);
  const view: PoolView = {
    address: a.address ?? idToAddress(p.id) ?? "",
    name: a.name ?? "",
    dex,
    createdAt: a.pool_created_at ?? null,
    reserveUsd,
    liquidityUsd: reserveUsd,
    tokenSide,
    tokenLiqUsd: tokenLiq ?? reserveUsd / 2,
    otherLiqUsd: otherLiq,
    otherMint: (tokenSide === "base" ? quoteAddr : baseAddr) ?? null,
    exitLiqUsd: (bondingCurve ? tokenLiq : otherLiq) ?? reserveUsd / 2,
    drained,
    anomalous,
    fake,
    tokenBalance,
    bondingCurve,
    attrs: a,
  };
  view.liquidityUsd = realReserveUsd(view);
  return view;
}

export function poolsOf(token: TokenResponse, mint: string): PoolView[] {
  return (token.included ?? []).filter(isPool).map((p) => poolView(p, mint));
}

/** A new main pool must be this much deeper than the previous one to replace it (no flip-flopping between pools). */
export const MAIN_POOL_SWITCH_RATIO = 1.5;

/**
 * Deepest non-anomalous pool by `liquidityUsd` (what sellers can get out, not the listed reserve), or null. With
 * `prevAddress` (the main pool of the previous verdict), that pool is kept while it is still listed and sane,
 * unless another one is at least 1.5 times deeper: the hysteresis only settles near-ties, it never keeps a pool
 * that has become the smaller one by that much.
 */
export function mainPoolOf(pools: PoolView[], prevAddress?: string | null): PoolView | null {
  let best: PoolView | null = null;
  for (const p of pools) {
    if (p.anomalous) continue;
    if (!best || p.liquidityUsd > best.liquidityUsd) best = p;
  }
  const prev = prevAddress ? pools.find((p) => p.address === prevAddress && !p.anomalous) : undefined;
  if (best && prev && prev !== best && best.liquidityUsd < MAIN_POOL_SWITCH_RATIO * prev.liquidityUsd) return prev;
  return best;
}

/**
 * USD a pool can really pay out. Lopsided (anomalous) pool: twice the smaller side. Otherwise, with composition
 * known and outside a bonding curve, the reserve but at most twice the other (SOL/USDC) side: a seller is paid
 * from that side, so a pool whose listed reserve is nearly all token (a stale `reserve_in_usd` after the SOL
 * was pulled, or a concentrated pool parked above the price) holds about that much, not its listed reserve.
 * Bonding curves (virtual reserves) and pools without composition: the reserve.
 */
export function realReserveUsd(p: PoolView): number {
  if (p.anomalous) return 2 * Math.max(0, Math.min(p.tokenLiqUsd, p.otherLiqUsd ?? 0));
  if (!p.bondingCurve && p.otherLiqUsd !== null) return Math.max(0, Math.min(p.reserveUsd, 2 * p.otherLiqUsd));
  return p.reserveUsd;
}

/**
 * Total USD liquidity of a token across all its pools that can be real: CoinGecko's `total_reserve_in_usd`
 * less what the listed pools claim beyond their `liquidityUsd` (fake, drained or lopsided reserves), never
 * below what the listed pools hold. A pool whose claimed reserve exceeds the total is one CoinGecko already
 * left out of it (fake-reserve pools usually are) and is not subtracted again. Without a total: the listed pools.
 */
export function saneTotalUsd(pools: PoolView[], totalReserveUsd: number | null): number {
  const listed = pools.reduce((s, p) => s + p.liquidityUsd, 0);
  if (totalReserveUsd === null) return listed;
  let t = totalReserveUsd;
  for (const p of pools) {
    const claimed = num(p.attrs.reserve_in_usd) ?? p.reserveUsd;
    const excess = claimed - p.liquidityUsd;
    if (excess > 0 && claimed <= totalReserveUsd) t -= excess;
  }
  return Math.max(t, listed);
}

/**
 * Price impact (%) of selling `usd` worth of the token into a pool whose other (SOL/USDC) side holds `quoteLiqUsd`.
 *
 * Constant product: token reserve x, quote reserve y, spot price y/x. Selling dx tokens pays out
 * dy = y·dx / (x + dx), i.e. the price received is x / (x + dx) of spot, so impact = dx / (x + dx). In USD at
 * spot, with X = the value sold and T = x·price, impact = X / (T + X). A constant-product pool keeps its two
 * sides equal in value (T = Q), so this is also X / (Q + X), and the payout Q·X / (Q + X) never exceeds Q.
 *
 * Most Solana pools are concentrated-liquidity (CLMM, DLMM, DAMM v2), where the sides are not equal: tokens
 * sold are absorbed only by quote liquidity at and below the current price, and the token-side inventory
 * above it serves buyers only. So the quote side Q is what bounds and prices a sell, and the impact is
 * approximated as X / (Q + X), the constant-product curve over Q. The token side would mislead both ways: a
 * pool holding $16k of token and $243k of SOL would read 5.9% for a $1,000 sell (it is ~0.4%), and one holding
 * $753k of token and $6k of SOL would read 0.13% (it is ~14%).
 */
export function sellImpactPct(quoteLiqUsd: number, usd: number): number | null {
  if (!(quoteLiqUsd > 0)) return null;
  return (100 * usd) / (quoteLiqUsd + usd);
}

/** `sellImpactPct` for a pool (see `PoolView.exitLiqUsd`). */
export function exitImpactPct(p: PoolView, usd: number): number | null {
  return sellImpactPct(p.exitLiqUsd, usd);
}

/** Wrapped SOL, USDC and USDT: selling into a pool against one of these pays out SOL or dollars. */
export const PAYOUT_MINTS = new Set([
  "So11111111111111111111111111111111111111112",
  "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
  "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",
]);

/**
 * Pools a sell can be split across: DEX pools (not bonding curves) against SOL, USDC or USDT that are neither
 * fake, lopsided nor drained, with something on the payout side.
 */
export function payoutPools(pools: PoolView[]): PoolView[] {
  return pools.filter(
    (p) => !p.anomalous && !p.fake && !p.drained && !p.bondingCurve && p.otherMint !== null && PAYOUT_MINTS.has(p.otherMint) && (p.otherLiqUsd ?? 0) > 0,
  );
}
