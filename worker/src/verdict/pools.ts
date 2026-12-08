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
  attrs: PoolAttributes;
}

/** Bonding-curve venues report virtual reserves, so lopsided composition is normal there. */
const LAUNCHPAD_DEX = /pump-fun|launchlab|dbc|moonshot|boop|launchpad|bonk-fun|believe|heaven/i;

/** Minimum ratio between the two sides of a pool's composition before it is treated as anomalous. */
export const MIN_SIDE_RATIO = 0.02;
/** Fake-reserve pools claim a large side; a drained pool (both sides ~0) is real and must stay visible. */
export const ANOMALY_MIN_SIDE_USD = 10_000;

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
  let anomalous = false;
  if (baseLiq !== null && quoteLiq !== null && !LAUNCHPAD_DEX.test(dex) && a.launchpad_details?.completed !== false) {
    const hi = Math.max(baseLiq, quoteLiq);
    const lo = Math.min(baseLiq, quoteLiq);
    anomalous = hi >= ANOMALY_MIN_SIDE_USD && lo / hi < MIN_SIDE_RATIO;
  }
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
    attrs: a,
  };
}

export function poolsOf(token: TokenResponse, mint: string): PoolView[] {
  return (token.included ?? []).filter(isPool).map((p) => poolView(p, mint));
}

/** Deepest non-anomalous pool, or null. */
export function mainPoolOf(pools: PoolView[]): PoolView | null {
  let best: PoolView | null = null;
  for (const p of pools) {
    if (p.anomalous) continue;
    if (!best || p.reserveUsd > best.reserveUsd) best = p;
  }
  return best;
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
