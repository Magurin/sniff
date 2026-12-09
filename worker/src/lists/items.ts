import { idToAddress, isToken, type PoolListResponse, type PoolResource, type TokenAttributes } from "../coingecko/types";
import { fixed, num, sig } from "../lib/num";
import type { Services } from "../services";
import { mainPoolOf, poolView } from "../verdict/pools";
import { getCachedVerdict } from "../verdict/service";
import type { Level } from "../verdict/types";

/** Contract v1.1 "Token list item". */
export interface TokenListItem {
  mint: string;
  name: string;
  symbol: string;
  imageUrl: string | null;
  poolAddress: string | null;
  dex: string | null;
  poolCreatedAt: string | null;
  priceUsd: string | null;
  priceChangeH24: string | null;
  liquidityUsd: string | null;
  volume24hUsd: string | null;
  level: Level | null;
  headline: string | null;
}

/** Concurrent fast verdicts per list request. */
export const LEVEL_CONCURRENCY = 5;

export function imageUrlOf(u: string | null | undefined): string | null {
  if (!u || /missing/i.test(u)) return null;
  return u;
}

/** One item per base token, in list order, from a pool list (trending, new). */
export function itemsFromPools(r: PoolListResponse, limit: number): TokenListItem[] {
  const tokens = new Map<string, TokenAttributes>();
  for (const inc of r.included ?? []) if (isToken(inc)) tokens.set(inc.attributes.address ?? idToAddress(inc.id) ?? "", inc.attributes);
  const seen = new Set<string>();
  const out: TokenListItem[] = [];
  for (const p of r.data ?? []) {
    const mint = idToAddress(p.relationships?.base_token?.data?.id);
    if (!mint || seen.has(mint)) continue;
    seen.add(mint);
    out.push(itemFromPool(p, mint, tokens.get(mint)));
    if (out.length >= limit) break;
  }
  return out;
}

/**
 * Search results: pools grouped by base token; each token is shown with its deepest matching pool and the
 * groups are ordered by the liquidity they hold across the matched pools, so the real token outranks
 * look-alikes that merely match the query.
 */
export function itemsFromSearch(r: PoolListResponse, limit: number): TokenListItem[] {
  const tokens = new Map<string, TokenAttributes>();
  for (const inc of r.included ?? []) if (isToken(inc)) tokens.set(inc.attributes.address ?? idToAddress(inc.id) ?? "", inc.attributes);
  const groups = new Map<string, { best: PoolResource; total: number; first: number }>();
  (r.data ?? []).forEach((p, i) => {
    const mint = idToAddress(p.relationships?.base_token?.data?.id);
    if (!mint) return;
    const reserve = num(p.attributes.reserve_in_usd) ?? 0;
    const g = groups.get(mint);
    if (!g) groups.set(mint, { best: p, total: reserve, first: i });
    else {
      g.total += reserve;
      if (reserve > (num(g.best.attributes.reserve_in_usd) ?? 0)) g.best = p;
    }
  });
  return [...groups.entries()]
    .sort(([, a], [, b]) => b.total - a.total || a.first - b.first)
    .slice(0, limit)
    .map(([mint, g]) => itemFromPool(g.best, mint, tokens.get(mint)));
}

export function itemFromPool(p: PoolResource, mint: string, t: TokenAttributes | undefined): TokenListItem {
  const a = p.attributes;
  const fallbackSymbol = (a.name ?? "").split("/")[0]?.trim() || "?";
  return {
    mint,
    name: t?.name ?? fallbackSymbol,
    symbol: t?.symbol ?? fallbackSymbol,
    imageUrl: imageUrlOf(t?.image_url),
    poolAddress: a.address ?? idToAddress(p.id),
    dex: p.relationships?.dex?.data?.id ?? null,
    poolCreatedAt: a.pool_created_at ?? null,
    priceUsd: sig(num(a.base_token_price_usd)),
    priceChangeH24: fixed(num(a.price_change_percentage?.h24)),
    liquidityUsd: fixed(num(a.reserve_in_usd), 0),
    volume24hUsd: fixed(num(a.volume_usd?.h24), 0),
    level: null,
    headline: null,
  };
}

/** Item for a token from /tokens/multi?include=top_pools (wallet balances). */
export function itemFromToken(t: TokenAttributes, pools: PoolResource[]): TokenListItem {
  const main = mainPoolOf(pools.map((p) => poolView(p, t.address)));
  // A pool's price change is the base token's; it only describes this token when the token is the base.
  const change = main && main.tokenSide === "base" ? fixed(num(main.attrs.price_change_percentage?.h24)) : null;
  return {
    mint: t.address,
    name: t.name ?? "Unknown token",
    symbol: t.symbol ?? "?",
    imageUrl: imageUrlOf(t.image_url),
    poolAddress: main?.address ?? null,
    dex: main?.dex ?? null,
    poolCreatedAt: main?.createdAt ?? null,
    priceUsd: sig(num(t.price_usd)),
    priceChangeH24: change,
    liquidityUsd: fixed(main ? main.reserveUsd : num(t.total_reserve_in_usd), 0),
    volume24hUsd: fixed(num(t.volume_usd?.h24), 0),
    level: null,
    headline: null,
  };
}

/** Runs `fn` over `items` with at most `limit` in flight. */
export async function mapLimit<T, R>(items: T[], limit: number, fn: (item: T, index: number) => Promise<R>): Promise<R[]> {
  const out = new Array<R>(items.length);
  let next = 0;
  const worker = async () => {
    while (next < items.length) {
      const i = next++;
      out[i] = await fn(items[i]!, i);
    }
  };
  await Promise.all(Array.from({ length: Math.min(limit, items.length) }, worker));
  return out;
}

/**
 * Fills `level`/`headline` of the first `count` items (those `eligible` allows) from `fast` verdicts,
 * reusing the verdict cache. A failed verdict leaves the item's level null; it never fails the list.
 */
export async function addLevels<T extends TokenListItem>(s: Services, items: T[], count: number, eligible: (item: T) => boolean = () => true): Promise<T[]> {
  const targets = items.slice(0, count).filter(eligible);
  await mapLimit(targets, LEVEL_CONCURRENCY, async (item) => {
    try {
      const v = await getCachedVerdict(s, item.mint, "fast");
      item.level = v.verdict.level;
      item.headline = v.verdict.headline;
    } catch (e) {
      console.warn("list verdict failed", item.mint, (e as Error)?.message ?? String(e));
    }
  });
  return items;
}
