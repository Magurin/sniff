import { idToAddress, isPool, type PoolAttributes, type TokenResponse } from "../coingecko/types";
import { num } from "../lib/num";

export interface PoolView {
  address: string;
  name: string;
  dex: string;
  createdAt: string | null;
  reserveUsd: number;
  /** Which side of the pair is the token we are judging. */
  tokenSide: "base" | "quote";
  /** USD value of the judged token's side of the pool (from include_composition). */
  tokenLiqUsd: number;
  otherLiqUsd: number | null;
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
export const FAKE = { minTokenSideUsd: 100_000, maxOtherSideRatio: MIN_SIDE_RATIO, hugeReserveUsd: 100_000_000, hugeTokenShare: 0.9, hugeMaxVolumeShare: 0.01 } as const;

export function poolView(
  p: { id?: string; attributes: PoolAttributes; relationships?: { base_token?: { data?: { id: string } }; quote_token?: { data?: { id: string } }; dex?: { data?: { id: string } } } },
  mint: string,
): PoolView {
  const a = p.attributes;
  const baseAddr = idToAddress(p.relationships?.base_token?.data?.id);
  const quoteAddr = idToAddress(p.relationships?.quote_token?.data?.id);
  const tokenSide: "base" | "quote" = quoteAddr === mint && baseAddr !== mint ? "quote" : "base";
  const reserveUsd = num(a.reserve_in_usd) ?? 0;
  const baseLiq = num(a.base_token_liquidity_usd);
  const quoteLiq = num(a.quote_token_liquidity_usd);
  const tokenLiq = tokenSide === "base" ? baseLiq : quoteLiq;
  const otherLiq = tokenSide === "base" ? quoteLiq : baseLiq;
  const dex = p.relationships?.dex?.data?.id ?? "unknown";
  const bondingCurve = LAUNCHPAD_DEX.test(dex) || a.launchpad_details?.completed === false;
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
  return {
    address: a.address ?? idToAddress(p.id) ?? "",
    name: a.name ?? "",
    dex,
    createdAt: a.pool_created_at ?? null,
    reserveUsd,
    tokenSide,
    tokenLiqUsd: tokenLiq ?? reserveUsd / 2,
    otherLiqUsd: otherLiq,
    anomalous,
    fake,
    tokenBalance,
    bondingCurve,
    attrs: a,
  };
}

export function poolsOf(token: TokenResponse, mint: string): PoolView[] {
  return (token.included ?? []).filter(isPool).map((p) => poolView(p, mint));
}

/** A new main pool must be this much deeper than the previous one to replace it (no flip-flopping between pools). */
export const MAIN_POOL_SWITCH_RATIO = 1.5;

/**
 * Deepest non-anomalous pool, or null. With `prevAddress` (the main pool of the previous verdict), that pool is
 * kept while it is still listed and sane, unless another one is at least 1.5 times deeper.
 */
export function mainPoolOf(pools: PoolView[], prevAddress?: string | null): PoolView | null {
  let best: PoolView | null = null;
  for (const p of pools) {
    if (p.anomalous) continue;
    if (!best || p.reserveUsd > best.reserveUsd) best = p;
  }
  const prev = prevAddress ? pools.find((p) => p.address === prevAddress && !p.anomalous) : undefined;
  if (best && prev && prev !== best && best.reserveUsd < MAIN_POOL_SWITCH_RATIO * prev.reserveUsd) return prev;
  return best;
}

/** USD a pool can really pay out: both sides for a sane pool, twice the smaller side for a lopsided one. */
export function realReserveUsd(p: PoolView): number {
  if (!p.anomalous) return p.reserveUsd;
  return 2 * Math.max(0, Math.min(p.tokenLiqUsd, p.otherLiqUsd ?? 0));
}

/**
 * Price impact (%) of selling `usd` worth of the token into a constant-product pool whose token side
 * holds `tokenLiqUsd`: out/spot = x / (x + dx)  =>  impact = dx / (x + dx).
 * Concentrated-liquidity pools are approximated by the same curve over their reported reserves.
 */
export function sellImpactPct(tokenLiqUsd: number, usd: number): number | null {
  if (!(tokenLiqUsd > 0)) return null;
  return (100 * usd) / (tokenLiqUsd + usd);
}
