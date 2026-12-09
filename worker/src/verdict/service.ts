import { LIQUIDITY_EVENT_DEXES, type CgResult } from "../coingecko/client";
import { idToAddress, type TokenInfoResponse, type TokenResponse } from "../coingecko/types";
import { ApiError } from "../lib/errors";
import { isoNow } from "../lib/num";
import { TTL } from "../lib/cache";
import type { Services } from "../services";
import { buildVerdict } from "./engine";
import { mainPoolOf, poolsOf, type PoolView } from "./pools";
import type { Facts } from "./signals";
import type { Depth, VerdictResponse } from "./types";

export interface MainPoolRef {
  mint: string;
  pool: string;
  dex: string;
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

export async function getVerdict(s: Services, address: string, depth: Depth): Promise<VerdictResponse> {
  const v = await getCachedVerdict(s, address, depth);
  // Votes change faster than market data, so community counts are always read fresh.
  return { ...v, community: await s.votes.community(v.mint) };
}

/** Verdict from the shared cache (or computed and cached), without community counts. */
export async function getCachedVerdict(s: Services, address: string, depth: Depth): Promise<VerdictResponse> {
  const key = `verdict:${depth}:${address}`;
  let v = await s.cache.get<VerdictResponse>(key);
  if (!v) {
    v = await computeVerdict(s, address, depth);
    await Promise.all([
      s.cache.put(key, v, v.cacheTtlSec),
      s.cache.put(`dec:${v.mint}`, v.token.decimals, TTL.decimals),
      v.market.mainPool
        ? s.cache.put<MainPoolRef>(`mainpool:${v.mint}`, { mint: v.mint, pool: v.market.mainPool.address, dex: v.market.mainPool.dex, reserveUsd: Number(v.market.liquidityUsd ?? 0) }, TTL.mainPool)
        : Promise.resolve(),
    ]);
  }
  return v;
}

export async function computeVerdict(s: Services, address: string, depth: Depth): Promise<VerdictResponse> {
  const r = await resolveToken(s, address);
  const missing: string[] = [];
  const info = value(r.info, "info", missing);
  const pools = poolsOf(r.token, r.mint);
  const mainPool = mainPoolOf(pools);

  const facts: Facts = {
    mint: r.mint,
    now: s.now(),
    token: r.token.data.attributes,
    info: info?.data?.attributes ?? null,
    pools,
    mainPool,
    poolDetail: null,
    topHolders: null,
    holdersChart: null,
    topTraders: null,
    trades: null,
    liquidityEvents: null,
  };

  if (depth === "full" && pools.length > 0) await addFullFacts(s, facts, mainPool, missing);
  if (missing.length) console.warn("verdict partial", r.mint, depth, missing.join(","));

  return buildVerdict({ facts, depth, resolvedFrom: r.resolvedFrom, asOf: isoNow(s.now()) });
}

async function addFullFacts(s: Services, f: Facts, main: PoolView | null, missing: string[]): Promise<void> {
  const none = Promise.resolve(null);
  const largeTradeUsd = Math.max(500, ((main?.reserveUsd ?? 0) * 5) / 100);
  const [pool, topHolders, holdersChart, topTraders, trades, liq] = await Promise.all([
    main ? s.cg.pool(main.address) : none,
    s.analyst ? s.cg.topHolders(f.mint) : none,
    s.analyst ? s.cg.holdersChart(f.mint) : none,
    s.analyst ? s.cg.topTraders(f.mint) : none,
    s.analyst ? s.cg.tokenTrades(f.mint, largeTradeUsd) : none,
    s.analyst && main && LIQUIDITY_EVENT_DEXES.has(main.dex) ? s.cg.liquidityEvents(main.address) : none,
  ]);
  f.poolDetail = pool ? (value(pool, "pool", missing)?.data?.attributes ?? null) : null;
  f.topHolders = topHolders ? value(topHolders, "top_holders", missing) : null;
  f.holdersChart = holdersChart ? value(holdersChart, "holders_chart", missing) : null;
  f.topTraders = topTraders ? value(topTraders, "top_traders", missing) : null;
  f.trades = trades ? value(trades, "trades", missing) : null;
  // 400 = DEX not supported for liquidity events; not an error.
  f.liquidityEvents = liq ? (liq.ok ? liq.data : (liq.status === 400 ? null : value(liq, "liquidity_events", missing))) : null;
}

/** Main pool for chart/activity endpoints: cached from a verdict, else one token call. */
export async function getMainPool(s: Services, address: string): Promise<MainPoolRef> {
  const cached = await s.cache.get<MainPoolRef>(`mainpool:${address}`);
  if (cached) return cached;
  const r = await resolveToken(s, address);
  const main = mainPoolOf(poolsOf(r.token, r.mint));
  if (!main) throw new ApiError("NOT_FOUND", "No trading pools found for this token.");
  const ref: MainPoolRef = { mint: r.mint, pool: main.address, dex: main.dex, reserveUsd: main.reserveUsd };
  await s.cache.put(`mainpool:${address}`, ref, TTL.mainPool);
  return ref;
}
