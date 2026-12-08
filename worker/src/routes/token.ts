import { Hono } from "hono";
import { LIQUIDITY_EVENT_DEXES } from "../coingecko/client";
import type { Env } from "../env";
import { isAddress } from "../lib/base58";
import { TTL } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { fixed, num, sig } from "../lib/num";
import type { AppVars } from "../app";
import { getMainPool, getVerdict } from "../verdict/service";
import { ATTRIBUTION } from "../verdict/types";

export const tokenRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

function addressParam(raw: string | undefined): string {
  const a = (raw ?? "").trim();
  if (!isAddress(a)) throw new ApiError("BAD_REQUEST", "Address must be a base58 Solana address (32–44 chars).");
  return a;
}

tokenRoutes.get("/:address/verdict", async (c) => {
  const address = addressParam(c.req.param("address"));
  const depthRaw = c.req.query("depth") ?? "fast";
  if (depthRaw !== "fast" && depthRaw !== "full") throw new ApiError("BAD_REQUEST", "depth must be fast or full.");
  const v = await getVerdict(c.var.services, address, depthRaw);
  return c.json(v);
});

const TF = new Set(["minute", "hour", "day"]);

tokenRoutes.get("/:mint/chart", async (c) => {
  const s = c.var.services;
  const mint = addressParam(c.req.param("mint"));
  const tf = c.req.query("tf") ?? "hour";
  if (!TF.has(tf)) throw new ApiError("BAD_REQUEST", "tf must be minute, hour or day.");
  const key = `chart:${tf}:${mint}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  const main = await getMainPool(s, mint);
  const r = await s.cg.ohlcv(main.pool, tf as "minute" | "hour" | "day", 200);
  if (!r.ok) throw new ApiError("UPSTREAM", `CoinGecko OHLCV failed (${r.status}): ${r.message}`);
  const list = r.data.data?.attributes?.ohlcv_list ?? [];
  const candles = [...list]
    .sort((a, b) => a[0] - b[0])
    .slice(-200)
    .map(([t, o, h, l, cl, v]) => [t, sig(num(o), 8), sig(num(h), 8), sig(num(l), 8), sig(num(cl), 8), fixed(num(v), 2)]);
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
    throw new ApiError("UPSTREAM", `CoinGecko token info failed (${info.status}): ${info.message}`);
  }
  const h = info.data.data.attributes.holders;
  const d = h?.distribution_percentage;
  const body = {
    mint,
    count: h?.count ?? null,
    distribution: d
      ? { top10: fixed(num(d.top_10)) ?? "0", "11_20": fixed(num(d["11_20"])) ?? "0", "21_40": fixed(num(d["21_40"])) ?? "0", rest: fixed(num(d.rest)) ?? "0" }
      : null,
    top:
      top?.ok
        ? [...top.data.data.attributes.holders]
            .sort((a, b) => a.rank - b.rank)
            .map((x) => ({
              rank: x.rank,
              address: x.address,
              label: x.label ?? null,
              percentage: fixed(num(x.percentage), 4) ?? "0",
              valueUsd: fixed(num(x.value), 2),
              unrealizedPnlUsd: fixed(num(x.unrealized_pnl_usd), 2),
            }))
        : [],
    trend7d:
      chart?.ok
        ? chart.data.data.attributes.token_holders_list
            .map(([t, n]) => [Math.floor(Date.parse(t) / 1000), Number(n)] as [number, number])
            .filter(([t, n]) => Number.isFinite(t) && Number.isFinite(n))
            .sort((a, b) => a[0] - b[0])
        : [],
    attribution: { ...ATTRIBUTION },
  };
  await s.cache.put(key, body, TTL.holders);
  return c.json(body);
});

tokenRoutes.get("/:mint/activity", async (c) => {
  const s = c.var.services;
  const mint = addressParam(c.req.param("mint"));
  const key = `activity:${mint}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  const main = await getMainPool(s, mint);
  const minUsd = Math.max(1000, main.reserveUsd * 0.01);
  const liqSupported = s.analyst && LIQUIDITY_EVENT_DEXES.has(main.dex);
  const [trades, liq] = await Promise.all([
    s.analyst ? s.cg.tokenTrades(main.mint, minUsd) : s.cg.poolTrades(main.pool, minUsd),
    liqSupported ? s.cg.liquidityEvents(main.pool) : Promise.resolve(null),
  ]);
  if (!trades.ok && !(liq && liq.ok)) {
    throw new ApiError("UPSTREAM", `CoinGecko trades failed (${trades.ok ? 0 : trades.status}).`);
  }
  const body = {
    mint: main.mint,
    largeTrades: trades.ok
      ? trades.data.data
          .map((t) => t.attributes)
          .filter((a) => (num(a.volume_in_usd) ?? 0) >= minUsd)
          .sort((a, b) => Date.parse(b.block_timestamp) - Date.parse(a.block_timestamp))
          .slice(0, 50)
          .map((a) => ({
            txHash: a.tx_hash,
            kind: a.kind,
            volumeUsd: fixed(num(a.volume_in_usd), 2) ?? "0",
            wallet: a.tx_from_address ?? "",
            at: a.block_timestamp,
          }))
      : [],
    liquidityEvents:
      liq && liq.ok
        ? liq.data.data
            .map((e) => e.attributes)
            .sort((a, b) => Date.parse(b.block_timestamp) - Date.parse(a.block_timestamp))
            .slice(0, 50)
            .map((a) => ({ txHash: a.tx_hash, kind: a.kind, volumeUsd: fixed(num(a.volume_in_usd), 2) ?? "0", at: a.block_timestamp }))
        : [],
    liquidityEventsSupported: liqSupported,
    attribution: { ...ATTRIBUTION },
  };
  await s.cache.put(key, body, TTL.activity);
  return c.json(body);
});
