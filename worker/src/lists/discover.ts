import type { CgResult } from "../coingecko/client";
import type { PoolListResponse, PoolResource } from "../coingecko/types";
import { num } from "../lib/num";
import type { Services } from "../services";

/**
 * `/onchain/pools/megafilter` query for the "new" list: Solana pools 1–24 h old holding at least $10k,
 * most traded first. Sorting by transaction count (not volume) keeps wash-traded concentrated-liquidity
 * pools with fictional reserves off the top; bonding-curve tokens never reach $10k of real reserve.
 */
export const NEW_LIST_QUERY = {
  networks: "solana",
  pool_created_hour_min: 1,
  pool_created_hour_max: 24,
  reserve_in_usd_min: 10_000,
  sort: "h24_tx_count_desc",
  include: "base_token",
  page: 1,
} as const;

/** Launchpad bonding-curve venues (virtual reserves). */
const LAUNCHPAD_DEX = /pump-fun|launchlab|dbc|moonshot|boop|launchpad|bonk-fun|believe|heaven/i;
/** Concentrated-liquidity venues, where a reserve can be parked far from the price and never trade. */
const CONCENTRATED_DEX = /clmm|dlmm|whirlpool|orca|^meteora$/i;
/** A concentrated pool whose reserve exceeds this multiple of its 24 h volume is not a usable market. */
export const CL_MAX_RESERVE_PER_VOLUME = 2;
/** Any pool this deep that trades less than 1/20 of its reserve a day is not believable for a token under 24 h old. */
export const DEEP_RESERVE_USD = 1_000_000;
export const DEEP_MAX_RESERVE_PER_VOLUME = 20;

/** Why a new pool is left out of the "new" list, or null to keep it. */
export function newPoolRejection(p: PoolResource): "bonding_curve" | "fake_reserve" | null {
  const a = p.attributes;
  const dex = p.relationships?.dex?.data?.id ?? "";
  if (LAUNCHPAD_DEX.test(dex) || a.launchpad_details?.completed === false) return "bonding_curve";
  const reserve = num(a.reserve_in_usd) ?? 0;
  const volume = num(a.volume_usd?.h24) ?? 0;
  if (CONCENTRATED_DEX.test(dex) && reserve > CL_MAX_RESERVE_PER_VOLUME * volume) return "fake_reserve";
  if (reserve >= DEEP_RESERVE_USD && reserve > DEEP_MAX_RESERVE_PER_VOLUME * volume) return "fake_reserve";
  return null;
}

/**
 * Pools for the "new" list: megafilter, filtered; CoinGecko's plain `new_pools` (filtered the same way
 * when anything is left) when megafilter fails (other plans, outage) or leaves nothing.
 */
export async function newListPools(s: Services): Promise<{ source: "megafilter" | "new_pools"; r: CgResult<PoolListResponse> }> {
  const mf = await s.cg.get<PoolListResponse>("/pools/megafilter", { ...NEW_LIST_QUERY });
  if (mf.ok) {
    const data = (mf.data.data ?? []).filter((p) => newPoolRejection(p) === null);
    if (data.length > 0) return { source: "megafilter", r: { ok: true, data: { ...mf.data, data } } };
    console.warn("megafilter: no usable pools, falling back to new_pools");
  } else console.warn("megafilter failed, falling back to new_pools", mf.status, mf.message);
  const np = await s.cg.newPools();
  if (!np.ok) return { source: "new_pools", r: np };
  // Mostly bonding curves there; keep the rest when some remain.
  const kept = (np.data.data ?? []).filter((p) => newPoolRejection(p) === null);
  return { source: "new_pools", r: kept.length > 0 ? { ok: true, data: { ...np.data, data: kept } } : np };
}
