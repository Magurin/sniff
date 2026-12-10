import { Hono } from "hono";
import type { AppVars } from "../app";
import type { Env } from "../env";
import { addLevels, itemsFromPools, itemsFromSearch } from "../lists/items";
import { walletTokens } from "../lists/wallet";
import { isAddress } from "../lib/base58";
import { TTL } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { isoNow } from "../lib/num";
import { skrNameOf } from "../solana/names";
import { RpcError, rpcUrlsOf } from "../solana/rpc";
import { ATTRIBUTION } from "../verdict/types";

export const listRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

export const LIST_MAX = 20;
export const DISCOVER_LEVELS = 10;
export const SEARCH_LEVELS = 5;

function addressParam(raw: string | undefined): string {
  const a = (raw ?? "").trim();
  if (!isAddress(a)) throw new ApiError("BAD_REQUEST", "Address must be a base58 Solana address (32–44 chars).");
  return a;
}

listRoutes.get("/discover", async (c) => {
  const s = c.var.services;
  const list = c.req.query("list") ?? "trending";
  if (list !== "trending" && list !== "new") throw new ApiError("BAD_REQUEST", "list must be trending or new.");
  const key = `discover:${list}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  const r = list === "trending" ? await s.cg.trendingPools() : await s.cg.newPools();
  if (!r.ok) throw new ApiError("UPSTREAM", `CoinGecko ${list} pools failed (${r.status}): ${r.message}`);
  const items = await addLevels(s, itemsFromPools(r.data, LIST_MAX), DISCOVER_LEVELS);
  const body = { list, items, attribution: { ...ATTRIBUTION }, asOf: isoNow(s.now()) };
  await s.cache.put(key, body, TTL.discover);
  return c.json(body);
});

listRoutes.get("/search", async (c) => {
  const s = c.var.services;
  const q = (c.req.query("q") ?? "").trim();
  if (q.length < 2 || q.length > 64) throw new ApiError("BAD_REQUEST", "q must be 2 to 64 characters.");
  const key = `search:${q.toLowerCase()}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  const r = await s.cg.searchPools(q);
  if (!r.ok) throw new ApiError("UPSTREAM", `CoinGecko search failed (${r.status}): ${r.message}`);
  const items = await addLevels(s, itemsFromSearch(r.data, LIST_MAX), SEARCH_LEVELS);
  const body = { q, items, attribution: { ...ATTRIBUTION } };
  await s.cache.put(key, body, TTL.search);
  return c.json(body);
});

listRoutes.get("/wallet/:address/tokens", async (c) => {
  const s = c.var.services;
  const wallet = addressParam(c.req.param("address"));
  const key = `wallet:${wallet}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  const { items, truncated } = await walletTokens(s, wallet);
  const body = { wallet, items, truncated, attribution: { ...ATTRIBUTION } };
  await s.cache.put(key, body, TTL.walletTokens);
  return c.json(body);
});

listRoutes.get("/name/:address", async (c) => {
  const s = c.var.services;
  const address = addressParam(c.req.param("address"));
  const key = `name:${address}`;
  const cached = await s.cache.get<{ address: string; skr: string | null }>(key);
  if (cached) return c.json(cached);

  let skr: string | null;
  try {
    skr = await skrNameOf(s.fetch, rpcUrlsOf(s.env), address);
  } catch (e) {
    // Never echo RPC error text verbatim: it can carry the provider URL.
    throw new ApiError("UPSTREAM", e instanceof RpcError ? e.message : "Name lookup failed.");
  }
  const body = { address, skr };
  await s.cache.put(key, body, TTL.name);
  return c.json(body);
});
