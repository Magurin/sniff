import { Hono } from "hono";
import type { AppVars } from "../app";
import type { PoolListResponse } from "../coingecko/types";
import type { Env } from "../env";
import { holdBack, SUBREQUEST_BUDGET, withBudget } from "../lists/budget";
import { newListPools } from "../lists/discover";
import { addLevelsReusing, checkListPools, itemsFromPools, ListMemo, type TokenListItem } from "../lists/items";
import { SEARCH_LEVELS, SEARCH_MIN_LEVELS, searchItems, type SearchItem } from "../lists/search";
import { walletTokens } from "../lists/wallet";
import { WATCH_MAX, watchCheck } from "../lists/watch";
import { isAddress } from "../lib/base58";
import { TTL } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { isoNow } from "../lib/num";
import { cachedSkrName } from "../solana/names";
import { RpcError } from "../solana/rpc";
import { ATTRIBUTION } from "../verdict/types";

export const listRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

export const LIST_MAX = 20;
export const DISCOVER_LEVELS = 10;
/** Discover badges are reused across list rebuilds for this long (≥ the list TTL). */
export const DISCOVER_BADGE_REUSE_SEC = 300;
/** Cache entries a discover rebuild writes once it is graded: the list (`discover:{list}`) and its memo (`badges:…`). */
export const DISCOVER_WRITES = 2;
/** A CoinGecko pool search that took longer than this leaves time to grade only the first matches (see `/search`). */
export const SEARCH_SLOW_MS = 4000;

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

  // Fetches stop where cache writes do, and the list's two writes are held back while it is built, so the list and its
  // badges are always saved: otherwise the next request rebuilds it cold, and a lost memo never lets it grow.
  const b = withBudget(s, SUBREQUEST_BUDGET, { cacheWrites: true }).s;
  const release = holdBack(s, DISCOVER_WRITES);
  let body: { list: string; items: TokenListItem[]; attribution: typeof ATTRIBUTION; asOf: string };
  let memo: ListMemo;
  try {
    const r = list === "trending" ? await b.cg.trendingPools() : (await newListPools(b)).r;
    if (!r.ok) throw new ApiError("UPSTREAM", `CoinGecko ${list} pools failed (${r.status}): ${r.message}`);
    // Liquidity as the verdict reads it (pool lists carry raw reserves, fake and stale ones included); the "new"
    // list leaves out tokens whose reserve is fake or whose pool was emptied, first by composition, then by verdict.
    const dropUnreal = list === "new";
    memo = await ListMemo.load(b, `badges:${key}`, DISCOVER_BADGE_REUSE_SEC);
    const checked = await checkListPools(b, itemsFromPools(r.data, LIST_MAX), memo, { dropUnreal });
    const items = await addLevelsReusing(b, checked, DISCOVER_LEVELS, memo, { dropUnreal });
    body = { list, items, attribution: { ...ATTRIBUTION }, asOf: isoNow(s.now()) };
  } finally {
    release();
  }
  // The list first: on a tight subrequest budget the response matters more than the memo.
  await s.cache.put(key, body, TTL.discover);
  await memo.save(b);
  return c.json(body);
});

listRoutes.get("/search", async (c) => {
  const s = c.var.services;
  const q = (c.req.query("q") ?? "").trim();
  if (q.length < 2 || q.length > 64) throw new ApiError("BAD_REQUEST", "q must be 2 to 64 characters.");
  const key = `search:${q.toLowerCase()}`;
  const cached = await s.cache.get<unknown>(key);
  if (cached) return c.json(cached);

  // As for discover: fetches stop where cache writes do, and the request's two writes are held back until they are
  // made (the pool-search answer as soon as it is in, the graded answer at the end), so `search:{q}` is always saved
  // and the next request for it costs one read.
  const budget = withBudget(s, SUBREQUEST_BUDGET, { cacheWrites: true });
  const b = budget.s;
  const releasePools = holdBack(s, 1);
  const release = holdBack(s, 1);
  let body: { q: string; items: SearchItem[]; attribution: typeof ATTRIBUTION };
  let slow = false;
  try {
    // CoinGecko's pool search is the slow step (6 to 7 s cold for "pump" or "sol"), so its raw answer is kept on its
    // own key and written before anything is graded: the write is deferred (`waitUntil`), so it lands even when the
    // phone has given up, and the next request for `q` starts from it.
    const poolsKey = `searchpools:${q.toLowerCase()}`;
    let pools = await s.cache.get<PoolListResponse>(poolsKey);
    if (!pools) {
      // Wall clock, not `s.now()`: this is how long the caller has already waited.
      const started = Date.now();
      const r = await b.cg.searchPools(q);
      if (!r.ok) throw new ApiError("UPSTREAM", `CoinGecko search failed (${r.status}): ${r.message}`);
      slow = Date.now() - started > SEARCH_SLOW_MS;
      pools = r.data;
      await s.cache.put(poolsKey, pools, TTL.search);
    }
    releasePools();
    // After a slow pool search only the first matches are graded (exact matches and look-alikes come first), so the
    // answer leaves before the app stops waiting (10 s); the rest is graded by the next request.
    const items = await searchItems(b, pools, q, LIST_MAX, { levels: slow ? SEARCH_MIN_LEVELS : SEARCH_LEVELS });
    body = { q, items, attribution: { ...ATTRIBUTION } };
  } finally {
    releasePools();
    release();
  }
  // Out of subrequests before every match was graded (a cold search on the Free plan), or graded only in part after a
  // slow pool search: the answer is kept only briefly, so the next request, which skips the pool search and finds most
  // of its verdicts cached (60 s), grades the rest instead of serving it for 5 min.
  await s.cache.put(key, body, budget.refused() > 0 || slow ? TTL.partial : TTL.search);
  return c.json(body);
});

listRoutes.post("/watch/check", async (c) => {
  let body: { mints?: unknown };
  try {
    body = await c.req.json();
  } catch {
    throw new ApiError("BAD_REQUEST", "Body must be JSON: { \"mints\": [\"base58\", ...] }.");
  }
  const raw = body?.mints;
  if (!Array.isArray(raw) || raw.some((m) => typeof m !== "string" || !isAddress(m.trim())))
    throw new ApiError("BAD_REQUEST", "mints must be an array of base58 Solana addresses.");
  const mints = [...new Set(raw.map((m: string) => m.trim()))];
  if (mints.length < 1 || mints.length > WATCH_MAX) throw new ApiError("BAD_REQUEST", `mints must hold 1 to ${WATCH_MAX} unique addresses.`);
  // Fetches stop where cache writes do; watchCheck holds back the writes of the list's entries (see `watchSetKeys`)
  // until the verdicts are in, so what this check computed is always saved for the next one.
  const items = await watchCheck(withBudget(c.var.services, SUBREQUEST_BUDGET, { cacheWrites: true }).s, mints);
  return c.json({ items, attribution: { ...ATTRIBUTION } });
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
  const address = addressParam(c.req.param("address"));
  try {
    return c.json(await cachedSkrName(c.var.services, address));
  } catch (e) {
    // Never echo RPC error text verbatim: it can carry the provider URL.
    throw new ApiError("UPSTREAM", e instanceof RpcError ? e.message : "Name lookup failed.");
  }
});
