import { idToAddress, isToken, type PoolListResponse, type PoolResource, type TokenAttributes } from "../coingecko/types";
import { fixed, num, sig } from "../lib/num";
import type { Services } from "../services";
import { mainPoolOf, poolView } from "../verdict/pools";
import { getCachedVerdict } from "../verdict/service";
import type { Level, VerdictResponse } from "../verdict/types";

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

/** A search result token: its deepest matching pool and what the matched pools say about it. */
export interface SearchGroup {
  mint: string;
  item: TokenListItem;
  /** Liquidity across the matched pools. */
  totalUsd: number;
  /** CoinGecko-listed (`coingecko_coin_id`). */
  listed: boolean;
  /** Creation time (ms) of its oldest matched pool, or null. */
  oldestPoolAt: number | null;
}

/**
 * Search results: pools grouped by base token; each token is shown with its deepest matching pool and the
 * groups are ordered by the liquidity they hold across the matched pools, so the real token outranks
 * look-alikes that merely match the query.
 */
export function searchGroups(r: PoolListResponse, limit: number): SearchGroup[] {
  const tokens = new Map<string, TokenAttributes>();
  for (const inc of r.included ?? []) if (isToken(inc)) tokens.set(inc.attributes.address ?? idToAddress(inc.id) ?? "", inc.attributes);
  const groups = new Map<string, { best: PoolResource; total: number; first: number; oldest: number | null }>();
  (r.data ?? []).forEach((p, i) => {
    const mint = idToAddress(p.relationships?.base_token?.data?.id);
    if (!mint) return;
    const reserve = num(p.attributes.reserve_in_usd) ?? 0;
    const created = p.attributes.pool_created_at ? Date.parse(p.attributes.pool_created_at) : NaN;
    const at = Number.isFinite(created) ? created : null;
    const g = groups.get(mint);
    if (!g) groups.set(mint, { best: p, total: reserve, first: i, oldest: at });
    else {
      g.total += reserve;
      if (reserve > (num(g.best.attributes.reserve_in_usd) ?? 0)) g.best = p;
      if (at !== null && (g.oldest === null || at < g.oldest)) g.oldest = at;
    }
  });
  return [...groups.entries()]
    .sort(([, a], [, b]) => b.total - a.total || a.first - b.first)
    .slice(0, limit)
    .map(([mint, g]) => {
      const t = tokens.get(mint);
      return { mint, item: itemFromPool(g.best, mint, t), totalUsd: g.total, listed: !!t?.coingecko_coin_id, oldestPoolAt: g.oldest };
    });
}

export function itemsFromSearch(r: PoolListResponse, limit: number): TokenListItem[] {
  return searchGroups(r, limit).map((g) => g.item);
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
    liquidityUsd: fixed(main ? main.liquidityUsd : num(t.total_reserve_in_usd), 0),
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

/** True for a verdict computed with a core call missing (contract v1.2 `verdict.partial`). */
export function isPartial(v: VerdictResponse): boolean {
  return (v.verdict as { partial?: boolean }).partial === true;
}

/**
 * Fills `level`/`headline` of the first `count` items that `eligible` allows from `fast` verdicts,
 * reusing the verdict cache. A failed verdict leaves the item's level null; it never fails the list.
 */
export async function addLevels<T extends TokenListItem>(s: Services, items: T[], count: number, eligible: (item: T) => boolean = () => true): Promise<T[]> {
  const targets = items.filter(eligible).slice(0, count);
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

interface Badge {
  level: Level;
  headline: string;
  /** epoch ms of the verdict */
  at: number;
}

/**
 * `addLevels` for a list that is rebuilt every few minutes (discover): levels are kept with the list
 * under `key` and reused for `reuseSec`, so a list cache miss only computes verdicts for tokens that
 * are new to the list or whose badge has aged out. Partial verdicts are shown but not kept.
 */
export async function addLevelsReusing<T extends TokenListItem>(s: Services, items: T[], count: number, key: string, reuseSec: number): Promise<T[]> {
  const now = s.now();
  const kept = (await s.cache.get<Record<string, Badge>>(key)) ?? {};
  const next: Record<string, Badge> = {};
  let changed = false;
  await mapLimit(items.slice(0, count), LEVEL_CONCURRENCY, async (item) => {
    const b = kept[item.mint];
    if (b && now - b.at < reuseSec * 1000) {
      item.level = b.level;
      item.headline = b.headline;
      next[item.mint] = b;
      return;
    }
    try {
      const v = await getCachedVerdict(s, item.mint, "fast");
      item.level = v.verdict.level;
      item.headline = v.verdict.headline;
      if (!isPartial(v)) {
        next[item.mint] = { level: v.verdict.level, headline: v.verdict.headline, at: now };
        changed = true;
      }
    } catch (e) {
      console.warn("list verdict failed", item.mint, (e as Error)?.message ?? String(e));
    }
  });
  if (changed) await s.cache.put(key, next, reuseSec);
  return items;
}
