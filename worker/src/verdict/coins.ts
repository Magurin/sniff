// CoinGecko main-API lookups used by the verdict: a listed coin's rank and categories (`/coins/{id}`) and
// coin search by ticker (`/search`). Both change slowly, so they are cached for a day and fetched only when absent.
import { cgMode, STATUS_NETWORK, STATUS_TIMEOUT, type CgResult } from "../coingecko/client";
import type { Services } from "../services";

const MAIN_HOSTS = {
  pro: "https://pro-api.coingecko.com/api/v3",
  demo: "https://api.coingecko.com/api/v3",
} as const;

export const COIN_TTL_SEC = 24 * 3600;

/** What the verdict needs from `/coins/{id}`. */
export interface CoinMeta {
  id: string;
  symbol: string;
  name: string;
  /** Market-cap rank; null when CoinGecko does not rank it. */
  rank: number | null;
  categories: string[];
  /** X/Twitter handle, lowercased, or null. */
  twitter: string | null;
  /** Solana mint of this coin, when CoinGecko lists one. */
  solanaMint: string | null;
}

/** One `/search` coin hit. */
export interface SearchCoin {
  id: string;
  name: string;
  symbol: string;
  rank: number | null;
}

interface CoinResponse {
  id: string;
  symbol?: string;
  name?: string;
  market_cap_rank?: number | null;
  categories?: Array<string | null> | null;
  links?: { twitter_screen_name?: string | null } | null;
  platforms?: Record<string, string | null> | null;
}

interface SearchResponse {
  coins?: Array<{ id: string; name?: string; symbol?: string; market_cap_rank?: number | null }>;
}

/** Normalizes an X/Twitter handle or profile path ("StellarOrg", "@x", "user/status/1") to a lowercase handle. */
export function twitterHandle(v: string | null | undefined): string | null {
  if (!v) return null;
  const h = v.trim().replace(/^https?:\/\/(www\.)?(twitter|x)\.com\//i, "").replace(/^@/, "").split(/[/?#]/)[0]?.toLowerCase();
  return h && /^[a-z0-9_]{1,30}$/.test(h) ? h : null;
}

async function mainGet<T>(s: Services, path: string): Promise<CgResult<T>> {
  const mode = cgMode(s.env);
  if (mode === "public") return { ok: false, status: 501, message: "main API needs a CoinGecko key" };
  const headers: Record<string, string> = { accept: "application/json" };
  headers[mode === "pro" ? "x-cg-pro-api-key" : "x-cg-demo-api-key"] = s.env.COINGECKO_API_KEY!;
  try {
    // Main-API calls cost credits too: count them in the same daily budget as on-chain calls.
    s.cg.budget?.take();
    const res = await s.fetch(`${MAIN_HOSTS[mode]}${path}`, { headers, signal: AbortSignal.timeout(4000) });
    if (!res.ok) return { ok: false, status: res.status, message: `HTTP ${res.status}` };
    return { ok: true, data: (await res.json()) as T };
  } catch (e) {
    const name = (e as { name?: string })?.name;
    const timeout = name === "TimeoutError" || name === "AbortError";
    return { ok: false, status: timeout ? STATUS_TIMEOUT : STATUS_NETWORK, message: timeout ? "timeout" : String(e) };
  }
}

function coinKey(id: string): string {
  return `cgcoin:${id}`;
}

function searchKey(q: string): string {
  return `cgsearch:${q.trim().toLowerCase()}`;
}

/** Cached `/coins/{id}` (rank, categories, X handle, Solana mint). */
export async function coinMeta(s: Services, id: string, opts: { cacheOnly?: boolean } = {}): Promise<CgResult<CoinMeta> | null> {
  const cached = await s.cache.get<CoinMeta>(coinKey(id));
  if (cached) return { ok: true, data: cached };
  if (opts.cacheOnly) return null;
  const r = await mainGet<CoinResponse>(
    s,
    `/coins/${encodeURIComponent(id)}?localization=false&tickers=false&market_data=false&community_data=false&developer_data=false`,
  );
  if (!r.ok) return r;
  const c = r.data;
  const meta: CoinMeta = {
    id: c.id ?? id,
    symbol: c.symbol ?? "",
    name: c.name ?? "",
    rank: typeof c.market_cap_rank === "number" ? c.market_cap_rank : null,
    categories: (c.categories ?? []).filter((x): x is string => typeof x === "string"),
    twitter: twitterHandle(c.links?.twitter_screen_name),
    solanaMint: c.platforms?.solana || null,
  };
  await s.cache.put(coinKey(id), meta, COIN_TTL_SEC);
  return { ok: true, data: meta };
}

/** Cached `/search?query=` coin hits. With `cacheOnly`, null when nothing is cached. */
export async function searchCoins(s: Services, query: string, opts: { cacheOnly?: boolean } = {}): Promise<CgResult<SearchCoin[]> | null> {
  const cached = await s.cache.get<SearchCoin[]>(searchKey(query));
  if (cached) return { ok: true, data: cached };
  if (opts.cacheOnly) return null;
  const r = await mainGet<SearchResponse>(s, `/search?query=${encodeURIComponent(query.trim())}`);
  if (!r.ok) return r;
  const coins: SearchCoin[] = (r.data.coins ?? []).slice(0, 25).map((c) => ({
    id: c.id,
    name: c.name ?? "",
    symbol: c.symbol ?? "",
    rank: typeof c.market_cap_rank === "number" ? c.market_cap_rank : null,
  }));
  await s.cache.put(searchKey(query), coins, COIN_TTL_SEC);
  return { ok: true, data: coins };
}
