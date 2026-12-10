import { LIQUIDITY_EVENT_DEXES, type CgResult } from "../coingecko/client";
import { idToAddress, type OhlcvResponse, type TokenInfoResponse, type TokenResponse } from "../coingecko/types";
import { ApiError } from "../lib/errors";
import { isoNow } from "../lib/num";
import { TTL } from "../lib/cache";
import type { Services } from "../services";
import { coinMeta, searchCoins, twitterHandle, type CoinMeta } from "./coins";
import { buildVerdict, PARTIAL_TTL_SEC } from "./engine";
import { mainPoolOf, poolsOf, type PoolView } from "./pools";
import { coinIdOf, isEstablished, lpCheckApplies, needsCoin, T, type Facts, type InfoAttrs, type Lookalike } from "./signals";
import type { Depth, VerdictResponse } from "./types";

export interface MainPoolRef {
  mint: string;
  /** null: the token has no pools (chart and activity are empty). */
  pool: string | null;
  dex: string | null;
  reserveUsd: number;
}

function upstream(what: string, r: { status: number; message: string }): ApiError {
  return new ApiError("UPSTREAM", `CoinGecko ${what} failed (${r.status}): ${r.message}`);
}

function value<T>(r: CgResult<T>, label: string, missing: string[]): T | null {
  if (r.ok) return r.data;
  missing.push(`${label}:${r.status}`);
  return null;
}

interface Resolved {
  mint: string;
  resolvedFrom: "token" | "pool";
  token: TokenResponse;
  info: CgResult<TokenInfoResponse>;
}

/** Address -> token. Tries it as a mint, then as a pool (resolving to the pool's base token). */
export async function resolveToken(s: Services, address: string): Promise<Resolved> {
  if (await s.cache.get<boolean>(`nf:${address}`)) throw notFound();
  const [token, info] = await Promise.all([s.cg.token(address), s.cg.tokenInfo(address)]);
  if (token.ok) return { mint: address, resolvedFrom: "token", token: token.data, info };
  if (token.status !== 404) throw upstream("token lookup", token);

  const pool = await s.cg.pool(address);
  if (!pool.ok) {
    if (pool.status === 404) {
      await s.cache.put(`nf:${address}`, true, TTL.notFound);
      throw notFound();
    }
    throw upstream("pool lookup", pool);
  }
  const mint = idToAddress(pool.data.data.relationships?.base_token?.data?.id);
  if (!mint) throw upstream("pool lookup", { status: 502, message: "pool has no base token" });
  const [t2, i2] = await Promise.all([s.cg.token(mint), s.cg.tokenInfo(mint)]);
  if (!t2.ok) throw t2.status === 404 ? notFound() : upstream("token lookup", t2);
  return { mint, resolvedFrom: "pool", token: t2.data, info: i2 };
}

function notFound(): ApiError {
  return new ApiError("NOT_FOUND", "Address is neither a known token nor a pool on Solana.");
}

// ---------------------------------------------------------------- facts snapshot

/**
 * The raw facts both depths are graded on (token with top pools and composition, info, coin record), cached for
 * a minute so a full check right after a fast one sees the very same numbers.
 */
export interface Snapshot {
  mint: string;
  resolvedFrom: "token" | "pool";
  token: TokenResponse;
  info: InfoAttrs | null;
  coin: CoinMeta | null;
  /** Core calls that failed ("info:429"): the verdict is partial. */
  missing: string[];
  /** Main pool of the previous verdict (kept unless another pool is 1.5x deeper). */
  prevMainPool: string | null;
  /** Epoch ms the facts were fetched. */
  at: number;
}

export const SNAPSHOT_TTL_SEC = 60;

/** Info fields the verdict never reads; dropped to keep the cached snapshot small. */
const INFO_DROP = ["description", "gt_score_details", "websites", "image", "banner_image_url", "discord_url", "farcaster_url", "zora_url"];

function slimInfo(info: InfoAttrs | null): InfoAttrs | null {
  if (!info) return null;
  const out = { ...info } as Record<string, unknown>;
  for (const k of INFO_DROP) delete out[k];
  return out as InfoAttrs;
}

/** Statuses that mean "CoinGecko could not answer now" (as opposed to "there is no such record"). */
function transient(status: number): boolean {
  return status === 429 || status >= 500;
}

/** 501: the main API without a key (`coins.ts`, public mode) never answers; the look-alike check is then not made. */
const NO_MAIN_API = 501;

export async function loadSnapshot(s: Services, address: string): Promise<Snapshot> {
  const key = `facts:${address}`;
  const cached = await s.cache.get<Snapshot>(key);
  if (cached) return cached;
  const r = await resolveToken(s, address);
  const missing: string[] = [];
  const info = slimInfo(value(r.info, "info", missing)?.data?.attributes ?? null);
  const prev = await s.cache.get<MainPoolRef>(`mainpool:${r.mint}`);
  const snap: Snapshot = {
    mint: r.mint,
    resolvedFrom: r.resolvedFrom,
    token: r.token,
    info,
    coin: null,
    missing,
    prevMainPool: prev?.pool ?? null,
    at: s.now(),
  };
  const f = factsOf(snap);
  if (needsCoin(f)) {
    const c = await coinMeta(s, coinIdOf(f)!);
    if (c?.ok) snap.coin = c.data;
    else if (c && transient(c.status)) missing.push(`coin:${c.status}`);
  }
  await s.cache.put(key, snap, missing.length ? PARTIAL_TTL_SEC : SNAPSHOT_TTL_SEC);
  return snap;
}

/** Fast facts of a snapshot. */
export function factsOf(snap: Snapshot): Facts {
  const pools = poolsOf(snap.token, snap.mint);
  return {
    mint: snap.mint,
    now: snap.at,
    token: snap.token.data.attributes,
    info: snap.info,
    pools,
    mainPool: mainPoolOf(pools, snap.prevMainPool),
    poolDetail: null,
    topHolders: null,
    holdersChart: null,
    topTraders: null,
    trades: null,
    liquidityEvents: null,
    coin: snap.coin,
    // Without a CoinGecko key (local development) the record never comes (`coin:501`): the same cap then holds for
    // good, which grades USDC better than "Mint authority is still active" would, though no later check lifts it.
    coinMissing: snap.missing.some((m) => m.startsWith("coin:")),
  };
}

// ---------------------------------------------------------------- verdicts

export async function getVerdict(s: Services, address: string, depth: Depth): Promise<VerdictResponse> {
  const v = await getCachedVerdict(s, address, depth);
  // Votes change faster than market data, so community counts are always read fresh.
  return { ...v, community: await s.votes.community(v.mint) };
}

/**
 * Verdict from the shared cache (or computed and cached), without community counts. Computing a full verdict
 * also refreshes the cached fast one from the same facts, so the two never tell different stories.
 */
export async function getCachedVerdict(s: Services, address: string, depth: Depth): Promise<VerdictResponse> {
  const key = `verdict:${depth}:${address}`;
  const hit = await s.cache.get<VerdictResponse>(key);
  if (hit) return hit;
  const { fast, full, keepFast } = await computeVerdicts(s, address, depth);
  const main = fast.market.mainPool;
  await Promise.all([
    // A full pass whose look-alike check failed knows less about the name than a cached fast verdict may: keep that one.
    keepFast ? Promise.resolve() : s.cache.put(`verdict:fast:${address}`, fast, fast.cacheTtlSec),
    full ? s.cache.put(`verdict:full:${address}`, full, full.cacheTtlSec) : Promise.resolve(),
    s.cache.put(`dec:${fast.mint}`, fast.token.decimals, TTL.decimals),
    main
      ? s.cache.put<MainPoolRef>(`mainpool:${fast.mint}`, { mint: fast.mint, pool: main.address, dex: main.dex, reserveUsd: Number(fast.market.liquidityUsd ?? 0) }, TTL.mainPool)
      : Promise.resolve(),
  ]);
  return full ?? fast;
}

export async function computeVerdict(s: Services, address: string, depth: Depth): Promise<VerdictResponse> {
  const { fast, full } = await computeVerdicts(s, address, depth);
  return full ?? fast;
}

/** `missing` labels of a full-depth look-alike check that could not finish (`search:429`, `coin:503`). */
const LOOKALIKE_MISSING = ["search", "coin"] as const;

/** A full-depth input that failed for now (429, 5xx, timeout), as opposed to "not applicable" (400, 404). */
function transientMissing(m: string): boolean {
  return transient(Number(m.split(":").pop()));
}

/**
 * The fast verdict, and with `depth=full` the full one, both graded on one snapshot of the token. The full level
 * is `max(fast level, level of all signals)`, and the fast verdict is what `verdict.fastLevel` reports.
 * `keepFast`: the full pass's look-alike check failed, so its fast verdict should not replace a cached one.
 */
export async function computeVerdicts(
  s: Services,
  address: string,
  depth: Depth,
): Promise<{ fast: VerdictResponse; full?: VerdictResponse; keepFast?: boolean }> {
  const snap = await loadSnapshot(s, address);
  const base = factsOf(snap);
  const partial = snap.missing.length > 0;
  const asOf = isoNow(snap.at);
  const common = { resolvedFrom: snap.resolvedFrom, asOf, partial };
  if (partial) console.warn("verdict partial", snap.mint, snap.missing.join(","));

  if (depth === "fast") {
    // Never a network call for the look-alike check at fast depth: only what a full check already cached.
    base.lookalike = base.pools.length > 0 ? checked(await resolveLookalike(s, base, true)) : undefined;
    return { fast: buildVerdict({ facts: base, depth: "fast", ...common }) };
  }

  const full: Facts = { ...base };
  const missing: string[] = [];
  if (base.pools.length > 0) await addFullFacts(s, full, missing);
  if (missing.length) console.warn("full verdict without", snap.mint, missing.join(","));
  // A failed look-alike check says nothing about the name: the fast facts take what fast depth would (the cache).
  const lookalikeFailed = missing.some((m) => LOOKALIKE_MISSING.some((l) => m.startsWith(`${l}:`)));
  base.lookalike = lookalikeFailed ? checked(await resolveLookalike(s, base, true)) : full.lookalike;
  const fast = buildVerdict({ facts: base, depth: "fast", ...common });
  // Contract v1.2: a full-depth input that failed for now makes the full verdict partial (never NO_RED_FLAGS, 10 s);
  // 400/404 mean "not applicable" and do not. The fast verdict keeps its own partial flag (core calls only).
  const fullPartial = partial || missing.some(transientMissing);
  const fullV = buildVerdict({ facts: full, depth: "full", ...common, partial: fullPartial, fast: { level: fast.verdict.level, headline: fast.verdict.headline } });
  return { fast, full: fullV, keepFast: lookalikeFailed };
}

async function addFullFacts(s: Services, f: Facts, missing: string[]): Promise<void> {
  const none = Promise.resolve(null);
  const main = f.mainPool;
  const established = isEstablished(f);
  const largeTradeUsd = Math.max(500, ((main?.reserveUsd ?? 0) * 5) / 100);
  const [pool, topHolders, holdersChart, topTraders, trades, liq, closes, lookalike] = await Promise.all([
    // The pool detail (volume breakdown, LP lock) only feeds lp_unlocked and sell-volume context.
    main && lpCheckApplies(f) ? s.cg.pool(main.address) : none,
    s.analyst ? s.cg.topHolders(f.mint) : none,
    s.analyst ? s.cg.holdersChart(f.mint) : none,
    // early_traders_exited is not shown for established tokens.
    s.analyst && !established ? s.cg.topTraders(f.mint) : none,
    s.analyst ? s.cg.tokenTrades(f.mint, largeTradeUsd) : none,
    s.analyst && main && LIQUIDITY_EVENT_DEXES.has(main.dex) ? s.cg.liquidityEvents(main.address) : none,
    established ? none : loadCloses(s, f.mint, missing),
    resolveLookalike(s, f, false),
  ]);
  f.poolDetail = pool ? (value(pool, "pool", missing)?.data?.attributes ?? null) : null;
  f.topHolders = topHolders ? value(topHolders, "top_holders", missing) : null;
  f.holdersChart = holdersChart ? value(holdersChart, "holders_chart", missing) : null;
  f.topTraders = topTraders ? value(topTraders, "top_traders", missing) : null;
  f.trades = trades ? value(trades, "trades", missing) : null;
  // 400 = DEX not supported for liquidity events; not an error.
  f.liquidityEvents = liq ? (liq.ok ? liq.data : (liq.status === 400 ? null : value(liq, "liquidity_events", missing))) : null;
  f.closes = closes;
  if (isFailed(lookalike)) missing.push(`${lookalike.step}:${lookalike.status}`);
  f.lookalike = checked(lookalike);
}

interface ChartBody {
  candles?: Array<[number, string | null, string | null, string | null, string | null, string | null]>;
}

/** Hourly closes of the last 7 days: from the chart cache when the chart was just shown, else token OHLCV. */
async function loadCloses(s: Services, mint: string, missing: string[]): Promise<Array<[number, number]> | null> {
  const chart = await s.cache.get<ChartBody>(`chart:hour:${mint}`);
  if (chart?.candles && chart.candles.length >= 24) {
    return chart.candles
      .slice(-168)
      .map(([t, , , , c]) => [t, Number(c)] as [number, number])
      .filter(([t, c]) => Number.isFinite(t) && Number.isFinite(c));
  }
  const r = await s.cg.get<OhlcvResponse>(`/networks/solana/tokens/${mint}/ohlcv/hour`, { limit: 168, currency: "usd" });
  const data = value(r, "token_ohlcv", missing);
  if (!data) return null;
  return [...(data.data?.attributes?.ohlcv_list ?? [])]
    .sort((a, b) => a[0] - b[0])
    .map((row) => [row[0], Number(row[4])] as [number, number])
    .filter(([t, c]) => Number.isFinite(t) && Number.isFinite(c));
}

const norm = (x: string | null | undefined) => (x ?? "").trim().toLowerCase();

/**
 * The look-alike check could not finish now: `/search` (step "search") or the matched coin's `/coins/{id}` (step
 * "coin") answered 429, 5xx or timed out. `found`: when only the coin record failed, the look-alike the search
 * already matched, as a plain look-alike (its X account could not be compared).
 */
export interface LookalikeFailed {
  failed: true;
  step: "search" | "coin";
  status: number;
  found?: Lookalike;
}

function isFailed(x: Lookalike | LookalikeFailed | null | undefined): x is LookalikeFailed {
  return !!x && "failed" in x;
}

/** The look-alike as facts hold it: a failed search is "not checked" (undefined); a failed coin record keeps what the search found. */
function checked(x: Lookalike | LookalikeFailed | null | undefined): Lookalike | null | undefined {
  return isFailed(x) ? x.found : x;
}

/**
 * A coin CoinGecko ranks in the top 500 with this token's ticker or name (either way round) but a different
 * contract. undefined = not checked (established token, nothing cached at fast depth, or search not answered);
 * `{ failed }` = a CoinGecko call failed for now (never with `cacheOnly`).
 */
export async function resolveLookalike(s: Services, f: Facts, cacheOnly: boolean): Promise<Lookalike | LookalikeFailed | null | undefined> {
  if (isEstablished(f)) return undefined;
  const symbol = f.token.symbol ?? f.info?.symbol;
  const name = f.token.name ?? f.info?.name;
  if (!symbol?.trim()) return undefined;
  const r = await searchCoins(s, symbol, { cacheOnly });
  if (r && !r.ok && transient(r.status) && r.status !== NO_MAIN_API) return { failed: true, step: "search", status: r.status };
  if (!r?.ok) return undefined;
  const own = coinIdOf(f);
  const mine = new Set([norm(symbol), norm(name)].filter((x) => x.length > 0));
  const hits = r.data
    .filter((c) => c.rank !== null && c.rank <= T.impersonationMaxRank && c.id !== own)
    .filter((c) => mine.has(norm(c.symbol)) || mine.has(norm(c.name)))
    .sort((a, b) => a.rank! - b.rank!);
  const best = hits[0];
  if (!best) return null;
  const meta = await coinMeta(s, best.id, { cacheOnly });
  const handle = twitterHandle((f.info as { twitter_handle?: string | null } | null)?.twitter_handle);
  const found: Lookalike = {
    id: best.id,
    name: best.name,
    symbol: best.symbol,
    rank: best.rank!,
    sameTwitter: !!handle && meta?.ok === true && meta.data.twitter === handle,
  };
  // Without the coin record a copied X account (danger) reads as a plain look-alike (warn): keep that one, but mark
  // the check unfinished so the full verdict is partial.
  if (meta && !meta.ok && transient(meta.status) && meta.status !== NO_MAIN_API) return { failed: true, step: "coin", status: meta.status, found };
  // CoinGecko maps that coin to this very mint: not a look-alike, just not linked on the onchain side yet.
  if (meta?.ok && meta.data.solanaMint === f.mint) return null;
  return found;
}

/**
 * Pool for chart/activity endpoints: the main pool; for a token whose listed pools are all lopsided (USDC, whose
 * top pools are fake MONERO/USDC pools), the deepest of them that is not fake, else the deepest one; null only
 * for a token without pools. A known token is never NOT_FOUND here.
 */
export function chartPoolOf(pools: PoolView[]): PoolView | null {
  const deepest = (xs: PoolView[]) => xs.reduce<PoolView | null>((a, b) => (!a || b.liquidityUsd > a.liquidityUsd ? b : a), null);
  return mainPoolOf(pools) ?? deepest(pools.filter((p) => !p.fake)) ?? deepest(pools);
}

/** Main pool for chart/activity endpoints: cached from a verdict, else one token call (see `chartPoolOf`). */
export async function getMainPool(s: Services, address: string): Promise<MainPoolRef> {
  const cached = await s.cache.get<MainPoolRef>(`mainpool:${address}`);
  if (cached) return cached;
  const r = await resolveToken(s, address);
  const main = chartPoolOf(poolsOf(r.token, r.mint));
  const ref: MainPoolRef = { mint: r.mint, pool: main?.address ?? null, dex: main?.dex ?? null, reserveUsd: main?.liquidityUsd ?? 0 };
  await s.cache.put(`mainpool:${address}`, ref, TTL.mainPool);
  return ref;
}
