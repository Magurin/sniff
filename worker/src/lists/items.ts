import { MULTI_MAX } from "../coingecko/client";
import { idToAddress, isPool, isToken, type PoolListResponse, type PoolResource, type TokenAttributes } from "../coingecko/types";
import { fixed, num, sig } from "../lib/num";
import { TTL, WRITE_RESERVE } from "../lib/cache";
import type { Services } from "../services";
import { mainPoolOf, poolView, saneTotalUsd, STALE_RESERVE_RATIO } from "../verdict/pools";
import { PARTIAL_HEADLINE } from "../verdict/engine";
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
  /**
   * Its listed reserve is not real: before grading, one of its pools has a fake reserve (the composition pre-screen,
   * see `screenSearch`); once graded, what its fast verdict found instead (see `settleSearch`).
   */
  unreal?: boolean;
  /** Its fast verdict says it uses another token's name: a `borrowed_name` or `impersonation` signal (see `settleSearch`). */
  borrower?: boolean;
  /** What the composition pre-screen found for it (`screenSearch`); absent when the token was not screened. */
  screen?: SearchScreen;
  /** It has no fast verdict in this answer (set by `settleSearch`). */
  ungraded?: boolean;
}

/** A search result token as its top pools' composition shows it, before any verdict (see `searchScreenOf`). */
export interface SearchScreen {
  /** The liquidity its verdict would count, or null when CoinGecko lists no pool for it. */
  liquidityUsd: number | null;
  /** One of its pools has a fake reserve, and the token is not an established one (as for the verdict's `fake_liquidity`). */
  fake: boolean;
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

/**
 * A pool list reduced to what `searchGroups` and `itemFromPool` read, for keeping a pool search in the cache
 * (`searchpools:{q}`): CoinGecko's answer is about 35 KB of JSON for 20 pools, most of it per-window trade counts and
 * volumes no list reads, and the cache also holds each entry in the isolate's memory. Reduced it is about 14 KB, the
 * size of a search answer. `searchGroups` gives the same groups for the reduced list as for the full one;
 * a field it starts to read has to be added here too.
 */
export function slimPoolList(r: PoolListResponse): PoolListResponse {
  const ref = (x: { id: string; type: string } | undefined) => (x ? { data: { id: x.id, type: x.type } } : undefined);
  return {
    data: (r.data ?? []).map((p) => {
      const a = p.attributes;
      return {
        id: p.id,
        type: p.type,
        attributes: {
          address: a.address,
          name: a.name,
          pool_created_at: a.pool_created_at,
          base_token_price_usd: a.base_token_price_usd,
          price_change_percentage: { h24: a.price_change_percentage?.h24 },
          volume_usd: { h24: a.volume_usd?.h24 },
          reserve_in_usd: a.reserve_in_usd,
        },
        relationships: { base_token: ref(p.relationships?.base_token?.data), dex: ref(p.relationships?.dex?.data) },
      };
    }),
    included: (r.included ?? []).filter(isToken).map((t) => {
      const { address, name, symbol, image_url, coingecko_coin_id } = t.attributes;
      return { id: t.id, type: t.type, attributes: { address, name, symbol, image_url, coingecko_coin_id } };
    }),
  };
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
    dex: dexOf(main?.dex),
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
 * A partial verdict whose level was raised only because a core call failed (its headline is PARTIAL_HEADLINE, which the
 * engine gives only a partial verdict that would otherwise have been NO_RED_FLAGS): list tiles show no badge for it.
 */
export function failedOnlyBadge(v: VerdictResponse): boolean {
  return isPartial(v) && v.verdict.headline === PARTIAL_HEADLINE;
}

/** A pool's DEX id for a list tile: null when CoinGecko did not say (`poolView` reads that as "unknown"). */
export function dexOf(dex: string | null | undefined): string | null {
  return dex && dex !== "unknown" ? dex : null;
}

/** What a list tile shows of a token's market, taken from its verdict when it has one (see `applyVerdict`). */
type Market = Pick<TokenListItem, "priceUsd" | "priceChangeH24" | "liquidityUsd" | "poolAddress" | "dex" | "poolCreatedAt">;

function marketOf(item: TokenListItem): Market {
  const { priceUsd, priceChangeH24, liquidityUsd, poolAddress, dex, poolCreatedAt } = item;
  return { priceUsd, priceChangeH24, liquidityUsd, poolAddress, dex, poolCreatedAt };
}

/**
 * Whether token `v`'s verdict says the reserve `shown` (an item as the pool list gave it) is not real: a
 * `fake_liquidity` danger signal, or the verdict's liquidity under STALE_RESERVE_RATIO of what the item showed (its
 * pool was emptied). With `mainPoolOnly`, that ratio counts only when the item's pool is the verdict's main pool: a
 * search item shows its deepest matched pool, and a spam pair ("POPCAT / TOPCAT") can claim many times what the real
 * token's verdict counts without the real token's reserve being any less real.
 */
export function reserveUnreal(shown: Pick<TokenListItem, "liquidityUsd" | "poolAddress">, v: VerdictResponse, opts: { mainPoolOnly?: boolean } = {}): boolean {
  if (v.signals.some((x) => x.id === "fake_liquidity" && x.severity === "danger")) return true;
  const listed = num(shown.liquidityUsd);
  const real = num(v.market.liquidityUsd);
  const emptied = real !== null && listed !== null && listed > 0 && real < STALE_RESERVE_RATIO * listed;
  if (!emptied) return false;
  return !opts.mainPoolOnly || (!!v.market.mainPool && v.market.mainPool.address === shown.poolAddress);
}

/**
 * The item's market, level and headline from its `fast` verdict, so a list tile shows what the token screen shows:
 * liquidity with fake, drained and lopsided reserves left out, and the price, 24 h change and pool of the verdict's
 * main pool (null change when the verdict has none), not those of whichever pool the list found (a dead copy's pool
 * can read +364% while the token is down 100%). Returns `reserveUnreal` for the item as it was.
 */
export function applyVerdict(item: TokenListItem, v: VerdictResponse): boolean {
  const unreal = reserveUnreal(item, v);
  // A partial verdict raised only because a call failed ("Some checks could not run right now") says nothing about the
  // token: the tile shows no badge rather than amber for the list's whole TTL. Partial verdicts whose level comes from
  // real signals keep their badge.
  const failedOnly = failedOnlyBadge(v);
  item.level = failedOnly ? null : v.verdict.level;
  item.headline = failedOnly ? null : v.verdict.headline;
  if (num(v.market.liquidityUsd) !== null) item.liquidityUsd = v.market.liquidityUsd;
  if (v.market.priceUsd !== null) item.priceUsd = v.market.priceUsd;
  item.priceChangeH24 = v.market.priceChange?.h24 ?? null;
  const main = v.market.mainPool;
  if (main) {
    item.poolAddress = main.address;
    item.dex = dexOf(main.dex);
    item.poolCreatedAt = main.createdAt;
  }
  return unreal;
}

/**
 * Fills `level`/`headline` (and the market, see `applyVerdict`) of the first `count` items that `eligible`
 * allows from `fast` verdicts, reusing the verdict cache. A failed verdict leaves the item's level null; it
 * never fails the list. `onVerdict` sees each verdict applied, with `applyVerdict`'s answer. Once `opts.live` answers
 * false no further verdict is started and none is applied: the caller has stopped waiting and is sending the items as
 * they are (a search past its deadline, see `searchItems`).
 */
export async function addLevels<T extends TokenListItem>(
  s: Services,
  items: T[],
  count: number,
  eligible: (item: T) => boolean = () => true,
  onVerdict?: (item: T, v: VerdictResponse, unreal: boolean) => void,
  opts: { live?: () => boolean } = {},
): Promise<T[]> {
  const live = opts.live ?? (() => true);
  const targets = items.filter(eligible).slice(0, count);
  await mapLimit(targets, LEVEL_CONCURRENCY, async (item) => {
    if (!live()) return;
    try {
      const v = await getCachedVerdict(s, item.mint, "fast");
      if (!live()) return;
      const unreal = applyVerdict(item, v);
      onVerdict?.(item, v, unreal);
    } catch (e) {
      console.warn("list verdict failed", item.mint, (e as Error)?.message ?? String(e));
    }
  });
  return items;
}

interface Badge {
  level: Level;
  headline: string;
  liquidityUsd?: string | null;
  /**
   * The item's market as its verdict gave it (see `applyVerdict`); absent in badges kept by older builds. Its pool and
   * liquidity are reused; its price and 24 h change only while the list's own are not usable (see `addLevelsReusing`).
   */
  market?: Market;
  /** The verdict says the item's listed reserve is not real (see `applyVerdict`). */
  unreal?: boolean;
  /** epoch ms of the verdict */
  at: number;
}

/** What a list item's pool can really pay out, from `tokens/multi` with composition. */
interface PoolCheck {
  /** `liquidityUsd` of the item's pool (or a cap on it), or null when there is nothing to correct. */
  liquidityUsd: number | null;
  /** A pool of the token has a fake reserve, or the item's pool was emptied / is nearly all token. */
  unreal: boolean;
  /** epoch ms */
  at: number;
}

/**
 * What a list that is rebuilt every few minutes (discover) keeps between rebuilds, in one cache entry (one read,
 * one write per rebuild): verdict badges and pool checks per mint, each reused for `reuseSec`.
 */
export class ListMemo {
  badges: Record<string, Badge> = {};
  pools: Record<string, PoolCheck> = {};
  private kept: { badges: Record<string, Badge>; pools: Record<string, PoolCheck> } = { badges: {}, pools: {} };
  private changed = false;

  private constructor(
    private readonly key: string,
    readonly reuseSec: number,
    readonly now: number,
  ) {}

  static async load(s: Services, key: string, reuseSec: number): Promise<ListMemo> {
    const m = new ListMemo(key, reuseSec, s.now());
    const v = await s.cache.get<{ badges?: Record<string, Badge>; pools?: Record<string, PoolCheck> }>(key);
    m.kept = { badges: v?.badges ?? {}, pools: v?.pools ?? {} };
    return m;
  }

  private fresh(x: { at: number } | undefined): boolean {
    return !!x && this.now - x.at < this.reuseSec * 1000;
  }

  /** A kept badge still in date (carried into the next memo), or undefined. */
  badge(mint: string): Badge | undefined {
    const b = this.kept.badges[mint];
    if (!this.fresh(b)) return undefined;
    this.badges[mint] = b!;
    return b;
  }

  setBadge(mint: string, b: Badge): void {
    this.badges[mint] = b;
    this.changed = true;
  }

  /** A kept pool check still in date (carried into the next memo), or undefined. */
  pool(mint: string): PoolCheck | undefined {
    const c = this.kept.pools[mint];
    if (!this.fresh(c)) return undefined;
    this.pools[mint] = c!;
    return c;
  }

  setPool(mint: string, c: PoolCheck): void {
    this.pools[mint] = c;
    this.changed = true;
  }

  async save(s: Services): Promise<void> {
    if (this.changed) await s.cache.put(this.key, { badges: this.badges, pools: this.pools }, this.reuseSec);
  }
}

/**
 * `addLevels` for a list that is rebuilt every few minutes (discover): levels are kept in `memo` and reused
 * for its `reuseSec`, so a list cache miss only computes verdicts for tokens that are new to the list or whose
 * badge has aged out. Partial verdicts are shown but not kept.
 * A kept badge brings back the verdict's pool and liquidity, not its price: the price and 24 h change come fresh from
 * the list whenever the list item's pool is the badge's main pool. When the pools differ, the badge's price and change
 * are shown while the badge is younger than a list rebuild (TTL.discover), and after that the list's price with no
 * 24 h change (the list's pool may be a dead copy's).
 * With `dropUnreal`, items whose verdict finds a fake or emptied reserve are left out of the result, and the
 * next items are graded in their place.
 * Past the first `count` (and those refills), items are graded lazily so the list carries no blank badges: an item
 * with a kept badge shows it, up to LAZY_LEVELS_MAX more are graded while the request has subrequests to spare
 * (their badges are kept, so the list fills up over rebuilds), and the rest are left out until they have one.
 */
export async function addLevelsReusing<T extends TokenListItem>(
  s: Services,
  items: T[],
  count: number,
  memo: ListMemo,
  opts: { dropUnreal?: boolean } = {},
): Promise<T[]> {
  const unreal = new Set<string>();
  /** Applies a kept badge; false when there is none in date. */
  const reuse = (item: T): boolean => {
    const b = memo.badge(item.mint);
    if (!b) return false;
    item.level = b.level;
    item.headline = b.headline;
    if (b.liquidityUsd) item.liquidityUsd = b.liquidityUsd;
    if (b.market) {
      const { priceUsd, priceChangeH24, ...pool } = b.market;
      if (pool.poolAddress && pool.poolAddress !== item.poolAddress) {
        if (memo.now - b.at < TTL.discover * 1000) {
          if (priceUsd !== null) item.priceUsd = priceUsd;
          item.priceChangeH24 = priceChangeH24;
        } else item.priceChangeH24 = null;
      }
      Object.assign(item, pool, { dex: dexOf(pool.dex) });
    }
    if (b.unreal) unreal.add(item.mint);
    return true;
  };
  const grade = async (item: T) => {
    if (reuse(item)) return;
    try {
      const v = await getCachedVerdict(s, item.mint, "fast");
      const bad = applyVerdict(item, v);
      if (bad) unreal.add(item.mint);
      if (!isPartial(v))
        memo.setBadge(item.mint, { level: v.verdict.level, headline: v.verdict.headline, liquidityUsd: item.liquidityUsd, market: marketOf(item), unreal: bad, at: memo.now });
    } catch (e) {
      console.warn("list verdict failed", item.mint, (e as Error)?.message ?? String(e));
    }
  };
  await mapLimit(items.slice(0, count), LEVEL_CONCURRENCY, grade);
  // Cold verdicts (~10 subrequests each) that fit before Cache API writes stop (limit - WRITE_RESERVE). A caller that
  // writes once the list is graded holds those writes back from the limit first (discover: `holdBack`).
  const room = () =>
    s.scope ? Math.max(0, Math.floor((s.scope.limit - WRITE_RESERVE - s.scope.used) / VERDICT_SUBREQUESTS)) : DROP_REFILL_MAX;
  let at = Math.min(count, items.length);
  if (opts.dropUnreal) {
    // Items left out make room: the next ones are graded so the list still opens with `count` badges, at most
    // DROP_REFILL_MAX more and only while the request has subrequests to spare.
    let extra = 0;
    while (at < items.length && extra < DROP_REFILL_MAX) {
      const missing = count - items.slice(0, at).filter((i) => !unreal.has(i.mint)).length;
      const n = Math.min(missing, DROP_REFILL_MAX - extra, room());
      if (n <= 0) break;
      const batch = items.slice(at, at + n);
      await mapLimit(batch, LEVEL_CONCURRENCY, grade);
      at += batch.length;
      extra += batch.length;
    }
  }
  const head = new Set(items.slice(0, at));
  const cold = items.slice(at).filter((i) => !reuse(i));
  const n = Math.min(LAZY_LEVELS_MAX, cold.length, room());
  if (n > 0) await mapLimit(cold.slice(0, n), LEVEL_CONCURRENCY, grade);
  // The graded head stays as it is (a failed verdict shows no badge); past it, only items with a level.
  return items.filter((i) => (head.has(i) || i.level !== null) && !(opts.dropUnreal && unreal.has(i.mint)));
}

/** Extra verdicts `addLevelsReusing` may run to replace items it left out. */
export const DROP_REFILL_MAX = 4;
/** Verdicts `addLevelsReusing` may run per request for items past the graded head (lazy grading). */
export const LAZY_LEVELS_MAX = 4;
/** Upper bound of the subrequests one cold fast verdict makes (token, info, coin; cache reads and writes). */
const VERDICT_SUBREQUESTS = 10;

/** One item checked against its token's top pools (with composition), as the verdict would read them. */
export function poolCheckOf(item: TokenListItem, t: TokenAttributes, pools: PoolResource[], now: number): PoolCheck {
  const views = pools.map((p) => poolView(p, item.mint));
  const own = views.find((v) => v.address === item.poolAddress);
  const shown = num(item.liquidityUsd);
  // The item's pool is not among the top pools: what can be real across all of them caps what it shows.
  const liq = own ? own.liquidityUsd : shown !== null && views.length > 0 ? Math.min(shown, saneTotalUsd(views, num(t.total_reserve_in_usd))) : null;
  const emptied = !!own && (own.drained || (shown !== null && shown > 0 && own.liquidityUsd < STALE_RESERVE_RATIO * shown));
  return { liquidityUsd: liq, unreal: emptied || views.some((v) => v.fake), at: now };
}

/**
 * Replaces each item's liquidity (the pool list's raw `reserve_in_usd`, which keeps fake and stale reserves)
 * with what its pool can really pay out, read from `tokens/multi?include=top_pools&include_composition=true`
 * (pool lists carry no composition): one call per 30 mints, results kept in `memo` so list rebuilds only look
 * up tokens new to the list. With `dropUnreal`, items whose token has a fake-reserve pool or whose pool was
 * emptied are left out. On failure the items are returned unchanged.
 */
export async function checkListPools<T extends TokenListItem>(s: Services, items: T[], memo: ListMemo, opts: { dropUnreal?: boolean } = {}): Promise<T[]> {
  const byMint = new Map(items.map((i) => [i.mint, i]));
  const todo = [...byMint.keys()].filter((m) => !memo.pool(m));
  for (let i = 0; i < todo.length; i += MULTI_MAX) {
    const chunk = todo.slice(i, i + MULTI_MAX);
    const r = await s.cg.tokensMulti(chunk);
    if (!r.ok) {
      console.warn("list tokens/multi failed", r.status, r.message);
      continue;
    }
    const pools = new Map<string, PoolResource>();
    for (const inc of r.data.included ?? []) if (isPool(inc)) pools.set(inc.id, inc);
    // A mint CoinGecko does not return is checked too (nothing to correct), so it is not asked for again.
    for (const m of chunk) memo.setPool(m, { liquidityUsd: null, unreal: false, at: memo.now });
    for (const t of r.data.data ?? []) {
      const mint = t.attributes?.address ?? idToAddress(t.id);
      const item = mint ? byMint.get(mint) : undefined;
      if (!mint || !item) continue;
      const refs = t.relationships?.top_pools?.data ?? [];
      memo.setPool(mint, poolCheckOf(item, t.attributes, refs.map((x) => pools.get(x.id)).filter((p): p is PoolResource => !!p), memo.now));
    }
  }
  for (const item of items) {
    const c = memo.pools[item.mint];
    if (c?.liquidityUsd != null) item.liquidityUsd = fixed(c.liquidityUsd, 0);
  }
  return opts.dropUnreal ? items.filter((i) => !memo.pools[i.mint]?.unreal) : items;
}
