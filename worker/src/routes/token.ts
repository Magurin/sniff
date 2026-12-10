import { Hono } from "hono";
import { LIQUIDITY_EVENT_DEXES } from "../coingecko/client";
import type { Env } from "../env";
import { isAddress } from "../lib/base58";
import { TTL } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { fixed, num, sig } from "../lib/num";
import type { AppVars } from "../app";
import type { Services } from "../services";
import { getMainPool, getVerdict, type MainPoolRef } from "../verdict/service";
import { ATTRIBUTION, type VerdictResponse } from "../verdict/types";

export const tokenRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

function addressParam(raw: string | undefined): string {
  const a = (raw ?? "").trim();
  if (!isAddress(a)) throw new ApiError("BAD_REQUEST", "Address must be a base58 Solana address (32–44 chars).");
  return a;
}

function stalable(e: unknown): boolean {
  return e instanceof ApiError && (e.code === "UPSTREAM" || e.code === "RATE_LIMITED");
}

tokenRoutes.get("/:address/verdict", async (c) => {
  const s = c.var.services;
  const address = addressParam(c.req.param("address"));
  const depthRaw = c.req.query("depth") ?? "fast";
  if (depthRaw !== "fast" && depthRaw !== "full") throw new ApiError("BAD_REQUEST", "depth must be fast or full.");
  try {
    return c.json(await getVerdict(s, address, depthRaw));
  } catch (e) {
    if (!stalable(e)) throw e;
    // Contract v1.2: a verdict up to 1 h past its TTL, flagged stale, beats an error when CoinGecko is down.
    const stale = await s.cache.getStale<VerdictResponse>(`verdict:${depthRaw}:${address}`);
    if (!stale) throw e;
    console.warn("serving stale verdict", address, (e as Error).message);
    return c.json({ ...stale, community: await s.votes.community(stale.mint), stale: true });
  }
});

/** Main pool from a cached verdict of either depth (no CoinGecko call), else the verdict service's lookup. */
async function mainPoolFor(s: Services, address: string): Promise<MainPoolRef> {
  for (const depth of ["fast", "full"] as const) {
    const v = await s.cache.get<VerdictResponse>(`verdict:${depth}:${address}`);
    const mp = v?.market?.mainPool;
    if (v && mp?.address) return { mint: v.mint, pool: mp.address, dex: mp.dex, reserveUsd: Number(v.market.liquidityUsd ?? 0) || 0 };
  }
  return getMainPool(s, address);
}

function str(v: unknown): string | null {
  return typeof v === "string" && v.length > 0 ? v : null;
}

function arr(v: unknown): unknown[] {
  return Array.isArray(v) ? v : [];
}

function rec(v: unknown): Record<string, unknown> {
  return v && typeof v === "object" && !Array.isArray(v) ? (v as Record<string, unknown>) : {};
}

/** CoinGecko `data.attributes`, tolerating `data: []` / null that fresh tokens return. */
function attrs(body: unknown): Record<string, unknown> {
  return rec(rec(rec(body).data).attributes);
}

function epochMs(v: unknown): number {
  return typeof v === "string" ? Date.parse(v) : NaN;
}

const TF = new Set(["minute", "hour", "day"]);

tokenRoutes.get("/:mint/chart", async (c) => {
  const s = c.var.services;
  const mint = addressParam(c.req.param("mint"));
  const tf = c.req.query("tf") ?? "hour";
  if (!TF.has(tf)) throw new ApiError("BAD_REQUEST", "tf must be minute, hour or day.");
  const key = `chart:${tf}:${mint}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  const main = await mainPoolFor(s, mint);
  // No pool at all: an empty chart (the verdict says there is no market), not NOT_FOUND.
  // Prices are the token's own, whichever side of the pool it is on.
  const r = main.pool ? await s.cg.ohlcv(main.pool, tf as "minute" | "hour" | "day", 200, main.mint) : null;
  // A pool too new to have candles may 404: that is an empty chart, not an outage.
  if (r && !r.ok && r.status !== 404) throw new ApiError("UPSTREAM", `CoinGecko OHLCV failed (${r.status}): ${r.message}`);
  const candles = arr(r?.ok ? attrs(r.data).ohlcv_list : [])
    .filter((row): row is unknown[] => Array.isArray(row) && row.length >= 6 && Number.isFinite(Number(row[0])))
    .map((row) => [Number(row[0]), ...row.slice(1, 6)] as [number, ...unknown[]])
    .sort((a, b) => a[0] - b[0])
    .slice(-200)
    .map(([t, o, h, l, cl, v]) => [t, sig(num(o), 8), sig(num(h), 8), sig(num(l), 8), sig(num(cl), 8), fixed(num(v), 2)])
    // A candle without prices helps nobody.
    .filter((row) => row[4] !== null);
  const body = { mint: main.mint, pool: main.pool, tf, candles, attribution: { ...ATTRIBUTION } };
  await s.cache.put(key, body, TTL.chart);
  return c.json(body);
});

tokenRoutes.get("/:mint/holders", async (c) => {
  const s = c.var.services;
  const mint = addressParam(c.req.param("mint"));
  const key = `holders:${mint}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  const none = Promise.resolve(null);
  const [info, top, chart] = await Promise.all([
    s.cg.tokenInfo(mint),
    s.analyst ? s.cg.topHolders(mint) : none,
    s.analyst ? s.cg.holdersChart(mint, "7") : none,
  ]);
  if (!info.ok) {
    if (info.status === 404) throw new ApiError("NOT_FOUND", "Token not found.");
    // Partial data beats an error: only fail when nothing at all came back.
    if (!top?.ok && !chart?.ok) throw new ApiError("UPSTREAM", `CoinGecko token info failed (${info.status}): ${info.message}`);
  }
  // Fresh tokens: holders.count/distribution_percentage are null, top_holders is `{"data": []}`,
  // holders_chart has an empty list. Every part is optional.
  const h = rec(info.ok ? attrs(info.data).holders : null);
  const d = rec(h.distribution_percentage);
  const pct = (v: unknown) => fixed(num(v)) ?? "0";
  const hasDist = ["top_10", "11_20", "21_40", "rest"].some((k) => num(d[k]) !== null);
  const count = num(h.count);
  const body = {
    mint,
    count: count !== null && count >= 0 ? Math.round(count) : null,
    distribution: hasDist ? { top10: pct(d.top_10), "11_20": pct(d["11_20"]), "21_40": pct(d["21_40"]), rest: pct(d.rest) } : null,
    top: arr(top?.ok ? attrs(top.data).holders : [])
      .map(rec)
      .filter((x) => str(x.address) !== null)
      .map((x, i) => ({
        rank: Number.isFinite(Number(x.rank)) && Number(x.rank) > 0 ? Number(x.rank) : i + 1,
        address: x.address as string,
        label: str(x.label),
        percentage: fixed(num(x.percentage), 4) ?? "0",
        valueUsd: fixed(num(x.value), 2),
        unrealizedPnlUsd: fixed(num(x.unrealized_pnl_usd), 2),
      }))
      .sort((a, b) => a.rank - b.rank),
    trend7d: arr(chart?.ok ? attrs(chart.data).token_holders_list : [])
      .filter((p): p is unknown[] => Array.isArray(p) && p.length >= 2)
      .map((p) => [Math.floor(epochMs(p[0]) / 1000), Number(p[1])] as [number, number])
      .filter(([t, n]) => Number.isFinite(t) && Number.isFinite(n))
      .sort((a, b) => a[0] - b[0]),
    attribution: { ...ATTRIBUTION },
  };
  await s.cache.put(key, body, info.ok ? TTL.holders : TTL.partial);
  return c.json(body);
});

tokenRoutes.get("/:mint/activity", async (c) => {
  const s = c.var.services;
  const mint = addressParam(c.req.param("mint"));
  const key = `activity:${mint}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  const main = await mainPoolFor(s, mint);
  const minUsd = Math.max(1000, (Number.isFinite(main.reserveUsd) ? main.reserveUsd : 0) * 0.01);
  const pool = main.pool;
  const liqSupported = s.analyst && pool !== null && main.dex !== null && LIQUIDITY_EVENT_DEXES.has(main.dex);
  // Token trades (Analyst) need no pool; without a pool and without Analyst there is nothing to list (empty, not 404).
  const [trades, liq] = await Promise.all([
    s.analyst ? s.cg.tokenTrades(main.mint, minUsd) : pool ? s.cg.poolTrades(pool, minUsd) : Promise.resolve(null),
    liqSupported ? s.cg.liquidityEvents(pool) : Promise.resolve(null),
  ]);
  // No trades recorded for the pool (404) is an empty list, like a chart without candles, not an outage.
  const tradesOk = !trades || trades.ok || trades.status === 404;
  if (!tradesOk && !(liq && liq.ok)) {
    throw new ApiError("UPSTREAM", `CoinGecko trades failed (${trades && !trades.ok ? trades.status : 0}).`);
  }
  const rows = (body: unknown) =>
    arr(rec(body).data)
      .map((x) => rec(rec(x).attributes))
      .filter((a) => str(a.tx_hash) !== null && Number.isFinite(epochMs(a.block_timestamp)))
      .sort((a, b) => epochMs(b.block_timestamp) - epochMs(a.block_timestamp));
  const body = {
    mint: main.mint,
    largeTrades: (trades?.ok ? rows(trades.data) : [])
      .filter((a) => (a.kind === "buy" || a.kind === "sell") && (num(a.volume_in_usd) ?? 0) >= minUsd)
      .slice(0, 50)
      .map((a) => ({
        txHash: a.tx_hash as string,
        kind: a.kind as "buy" | "sell",
        volumeUsd: fixed(num(a.volume_in_usd), 2) ?? "0",
        wallet: str(a.tx_from_address) ?? "",
        at: a.block_timestamp as string,
      })),
    liquidityEvents: (liq && liq.ok ? rows(liq.data) : [])
      .filter((a) => a.kind === "add" || a.kind === "remove")
      .slice(0, 50)
      .map((a) => ({ txHash: a.tx_hash as string, kind: a.kind as "add" | "remove", volumeUsd: fixed(num(a.volume_in_usd), 2) ?? "0", at: a.block_timestamp as string })),
    liquidityEventsSupported: liqSupported,
    attribution: { ...ATTRIBUTION },
  };
  // One source failed: keep the partial answer only briefly.
  await s.cache.put(key, body, tradesOk && (!liq || liq.ok || liq.status === 400) ? TTL.activity : TTL.partial);
  return c.json(body);
});
