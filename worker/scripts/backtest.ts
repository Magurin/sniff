// Backtest of the verdict engine against live CoinGecko data.
//
//   pnpm backtest -- --label   find and label dead/rugged Solana tokens from price history and liquidity
//                              events, verify the established mints, and freeze them in scripts/backtest-set.json
//   pnpm backtest -- --label-young   add the young-healthy control group to the frozen set (keeps the rest)
//   pnpm backtest              run the real engine (fast and full) on the frozen set, write ../docs/backtest.md
//
// Needs COINGECKO_API_KEY (Pro/Analyst) in .dev.vars. Requests are spaced to stay well under 500 calls/min.
// With BACKTEST_CACHE=<dir>, raw responses are kept on disk and replayed: re-grading after an engine change is free.
// With BACKTEST_NO_PRICE=1, the price-derived signals (drawdown, price_crash, price_spike) are switched off and the
// confusion tables and DANGER rates are printed instead of written to docs/backtest.md: the "dead" label (last close
// >= 90% below the peak) measures nearly what those signals measure, so this shows what the rest of the engine sees.
import { createHash } from "node:crypto";
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { LIQUIDITY_EVENT_DEXES } from "../src/coingecko/client";
import { idToAddress, isToken, type PoolListResponse, type TokenAttributes } from "../src/coingecko/types";
import type { Env } from "../src/env";
import { num, pctShort, usdShort } from "../src/lib/num";
import { makeServices, type Services } from "../src/services";
import { famousBorrowed } from "../src/verdict/famous";
import { computeVerdicts } from "../src/verdict/service";
import { drawdown, FAST_SIGNALS, FULL_SIGNALS, priceCrash, priceSpike } from "../src/verdict/signals";
import type { Level, VerdictResponse } from "../src/verdict/types";

const ROOT = join(import.meta.dirname, "..");
const SET_FILE = join(ROOT, "scripts", "backtest-set.json");
const NOTES_FILE = join(ROOT, "scripts", "backtest-notes.md");
const DOC_FILE = join(ROOT, "..", "docs", "backtest.md");

// ---------------------------------------------------------------- set

type Label = "established" | "dead" | "rugged" | "young-healthy" | "copycat";

interface Entry {
  mint: string;
  symbol: string;
  label: Label;
  /** How the label was decided (evidence, at labelling time). */
  reason: string;
  /** Labelling batch: absent for the first set (2026-12-09/10), "v2" for the set added on 2026-12-10 (see `--label-v2`). */
  batch?: "v2";
  /** v2: which rule picked it (fresh launch, young, copycat of X, named case, established). */
  group?: string;
}

interface BacktestSet {
  labelledAt: string;
  method: string;
  /** When and how the young-healthy control group was added (v1.2). */
  youngLabelledAt?: string;
  youngMethod?: string;
  /** When and how the v2 batch (fresh dead/rugged launches, young tokens up to 30 days, copycats, more established) was added. */
  v2LabelledAt?: string;
  v2Method?: string;
  entries: Entry[];
}

/** Established Solana tokens: [mint, expected CoinGecko coin id]. Each is verified against the API. */
const ESTABLISHED: Array<[string, string]> = [
  ["DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263", "bonk"],
  ["JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN", "jupiter-exchange-solana"],
  ["EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm", "dogwifcoin"],
  ["EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v", "usd-coin"],
  ["Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB", "tether"],
  ["jtojtomepa8beP8AuQc6eXt5FriJwfFMwQx2v2f9mCL", "jito-governance-token"],
  ["HZ1JovNiVvGrGNiiYvEozEVgZ58xaU3RKwX8eACQBCt3", "pyth-network"],
  ["4k3Dyjzvzp8eMZWUXbBCjEvwSkkk59S5iCNLY3QrkX6R", "raydium"],
  ["orcaEKTdK7LKz57vaAYr9QeNsVEPfiu6QeMU1kektZE", "orca"],
  ["mSoLzYCxHdYgdzU16g5QSh3i5K3z3KZK7ytfqcJm7So", "msol"],
  ["J1toso1uCk3RLmjorhTtrVwY9HJ7X8V9yYac6Y7kGCPn", "jito-staked-sol"],
  ["7GCihgDB8fe6KNjn2MYtkzZcRjQy3t9GHdC8uHYmW2hr", "popcat"],
  ["6p6xgHyF7AeE6TZkSmFsko444wqoP15icUSqi2jfGiPN", "official-trump"],
  ["2zMMhcVQEXDtdE6vsFS7S7D5oUodfJHE8vd1gnBouauv", "pudgy-penguins"],
  ["9BB6NFEcjBCtnNLFko2FqVQBq8HHM13kCyYcdQbgpump", "fartcoin"],
  ["DriFtupJYLTosbwoN8koMbEYSx54aFAVLddWsbksjwg7", "drift-protocol"],
  ["MEW1gQWJ3nEXg2qgERiKu7FAFj79PHvQVREQUzScPP5", "cat-in-a-dogs-world"],
];

/** Drained PumpSwap pools seen while recording test fixtures on 2026-12-08; judged by the same rules as the rest. */
const SEED_POOLS = ["9C1bausMjEUD37CUkiszhzKVXp3cwqDM4QR6k8s7PobW", "DFPjJ4pK5WHkMmBPKiovqrbTG1kg4yCc7sonrBnN9D3V"];

/** Labelling rules, applied to history only (never to the signals the engine reads). */
const RULE = {
  minAgeHours: 48,
  /** Drained pools are usually pulled within a day: the rug query looks from 24 h. */
  rugMinAgeHours: 24,
  maxAgeHours: 336,
  /** rugged: liquidity withdrawn (liquidity_events) as a share of withdrawn + what is left. */
  ruggedRemovedPct: 50,
  /** ...and at least this much in USD: emptying a $500 test pool is not a rug anyone bought into. */
  ruggedMinUsd: 5_000,
  /** dead: last hourly close at most this share of the highest hourly close. */
  deadDrawdownPct: 90,
  target: 25,
  maxRugged: 10,
  /** Keep at least this many bad tokens whose pool still holds >= $10k (harder cases). */
  minDeep: 8,
} as const;

/** Young-healthy control group: young unlisted tokens that survived their first days with real trading. */
const YOUNG = {
  minAgeHours: 72,
  maxAgeHours: 240,
  minReserveUsd: 50_000,
  minVolume24hUsd: 50_000,
  /** Second, wider pass (PumpSwap only, CoinGecko-listed tokens allowed): the first found almost no organic tokens. */
  wide: { maxAgeHours: 336, minReserveUsd: 20_000, minVolume24hUsd: 20_000 },
  /** Last hourly close at least this share of the highest hourly close (first candle skipped). */
  maxDrawdownPct: 50,
  /** Hourly candles with trading, out of the last 72: the pool traded through its first days. */
  minActiveHours72: 60,
  /**
   * Two-way price discovery over the last 72 hours: hourly log-return volatility and candles closing down.
   * Excludes "staircase" charts (a steady climb at ~1% hourly volatility, the pattern of bot-run pumps) and
   * concentrated-liquidity pools held flat.
   */
  minHourlyVolPct: 3,
  minDownCandles72: 25,
  maxHistoryChecks: 75,

  target: 10,
} as const;

const YOUNG_METHOD = `Candidates are unlisted Solana tokens (no CoinGecko coin id) from \`/onchain/pools/megafilter\` with a pool created ${YOUNG.minAgeHours / 24}–${YOUNG.maxAgeHours / 24} days before labelling and reserve ≥ ${usdShort(YOUNG.minReserveUsd)}, sorted by 24 h transactions and 24 h volume. A token is **young-healthy** when its pool still holds ≥ ${usdShort(YOUNG.wide.minReserveUsd)} and traded ≥ ${usdShort(YOUNG.wide.minVolume24hUsd)} in the last 24 h, it traded in at least ${YOUNG.minActiveHours72} of the last 72 hourly candles, its last hourly close is at most ${YOUNG.maxDrawdownPct}% below its highest hourly close (first candle skipped), and its price moved both ways (hourly volatility ≥ ${YOUNG.minHourlyVolPct}% and ≥ ${YOUNG.minDownCandles72} of the last 72 candles closing down). The last rule drops "staircase" charts: a first pass without it picked eight tokens climbing ~1% an hour with almost no down candles (several from the US-ticker families already in the dead set) and two concentrated-liquidity pools held flat, which are what bot-run pumps and fake-reserve pools look like, not healthy launches. Concentrated-liquidity pools are skipped. Because that population turned out to be almost all bot-run or fake-reserve pools, a second pass takes PumpSwap pools ${YOUNG.minAgeHours / 24}–${YOUNG.wide.maxAgeHours / 24} days old with reserve and 24 h volume ≥ ${usdShort(YOUNG.wide.minReserveUsd)}, CoinGecko-listed tokens allowed (young listed tokens are exactly the ones v1.2 no longer treats as established). One token per symbol, up to ${YOUNG.target}. Like the other labels these come from price, volume and reserve history only; "healthy" means it has not failed yet, not that it will not.`;

const METHOD = `Candidates are unlisted Solana tokens (no CoinGecko coin id) from \`/onchain/pools/megafilter\`, in two queries: (a) pools created ${RULE.minAgeHours / 24}–${RULE.maxAgeHours / 24} days before labelling with reserve ≥ $500, sorted by 24 h price change ascending, 24 h volume and 24 h transactions; (b) PumpSwap and Meteora DAMM v2 pools created ${RULE.rugMinAgeHours / 24}–${RULE.maxAgeHours / 24} days before labelling with reserve ≤ $500 (drained pools), sorted by 24 h volume and transactions. Each candidate's pool history is read: hourly OHLCV (\`pools/{pool}/ohlcv/hour\`, up to 14 days) and, for PumpSwap and Meteora DAMM v2, \`pools/{pool}/liquidity_events\`. Two drained PumpSwap pools noticed while recording the test fixtures on 2026-12-08 are added as candidates too. A token is **rugged** when withdrawals total ≥ ${RULE.ruggedRemovedPct}% of the pool (withdrawn ÷ (withdrawn + current reserve)) and at least ${usdShort(RULE.ruggedMinUsd)}, and **dead** when its last hourly close is ≥ ${RULE.deadDrawdownPct}% below its highest hourly close (first candle skipped). Candidates meeting neither rule are discarded, not labelled. One token per symbol and label is kept (copycat launches reuse names), up to ${RULE.maxRugged} rugged and, where available, ${RULE.minDeep} dead tokens whose pool still held ≥ $10k. Labels come from price and liquidity history only, not from the signals the engine grades.`;

// ---------------------------------------------------------------- env and throttled fetch

function loadEnv(): Env {
  const file = join(ROOT, ".dev.vars");
  const vars: Record<string, string> = {};
  if (existsSync(file)) {
    for (const line of readFileSync(file, "utf8").split(/\r?\n/)) {
      const i = line.indexOf("=");
      if (i > 0 && !line.trim().startsWith("#")) vars[line.slice(0, i).trim()] = line.slice(i + 1).trim().replace(/^"|"$/g, "");
    }
  }
  const key = process.env.COINGECKO_API_KEY ?? vars.COINGECKO_API_KEY;
  if (!key) throw new Error("COINGECKO_API_KEY is required (.dev.vars or environment)");
  return { COINGECKO_API_KEY: key, CG_PLAN: vars.CG_PLAN ?? "pro", CG_ANALYST: vars.CG_ANALYST ?? "1" };
}

const MIN_GAP_MS = 160; // <= 375 calls/min, under the Analyst plan's 500
let lastCall = 0;
let calls = 0;

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

const CACHE_DIR = process.env.BACKTEST_CACHE;
let replayed = 0;

/** Disk cache of raw CoinGecko answers, keyed by URL (the key travels in a header, never in the URL). */
function cachePath(url: string): string | null {
  if (!CACHE_DIR) return null;
  mkdirSync(CACHE_DIR, { recursive: true });
  return join(CACHE_DIR, createHash("sha256").update(url).digest("hex").slice(0, 32) + ".json");
}

const throttledFetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
  const url = String(input instanceof Request ? input.url : input);
  const file = cachePath(url);
  if (file && existsSync(file)) {
    const { status, body } = JSON.parse(readFileSync(file, "utf8")) as { status: number; body: string };
    replayed++;
    return new Response(body, { status, headers: { "content-type": "application/json" } });
  }
  const res = await liveFetch(input, init);
  if (file && (res.ok || res.status === 404 || res.status === 400)) {
    const body = await res.clone().text();
    writeFileSync(file, JSON.stringify({ url, status: res.status, body }));
  }
  return res;
}) as typeof fetch;

const liveFetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
  for (let attempt = 0; ; attempt++) {
    const wait = lastCall + MIN_GAP_MS - Date.now();
    lastCall = Math.max(Date.now(), lastCall + MIN_GAP_MS);
    if (wait > 0) await sleep(wait);
    calls++;
    const res = await fetch(input, init);
    if (res.status !== 429 || attempt >= 3) return res;
    await sleep(5_000 * (attempt + 1));
  }
}) as typeof fetch;

/**
 * With BACKTEST_NOW (ISO), the engine's clock is fixed there: re-grading answers replayed from BACKTEST_CACHE at
 * the moment they were graded first keeps time-windowed signals (24 h events, pool age) as they were. Batches graded
 * at another time get their own clock: `BACKTEST_NOW="2026-12-10T01:43:06Z;v2=2026-12-10T06:00:00Z"`.
 */
const CLOCKS: Map<string, number> = (() => {
  const m = new Map<string, number>();
  for (const part of (process.env.BACKTEST_NOW ?? "").split(";").map((x) => x.trim()).filter(Boolean)) {
    const eq = part.indexOf("=");
    const [batch, iso] = eq > 0 ? [part.slice(0, eq), part.slice(eq + 1)] : ["", part];
    const t = Date.parse(iso);
    if (Number.isFinite(t)) m.set(batch, t);
  }
  return m;
})();

function services(env: Env, batch = ""): Services {
  const fixed = CLOCKS.get(batch);
  return makeServices(env, { fetch: throttledFetch, sgt: null, ...(fixed !== undefined ? { now: () => fixed } : {}) });
}

// ---------------------------------------------------------------- labelling

interface Candidate {
  mint: string;
  symbol: string;
  pool: string;
  dex: string;
  createdAt: string;
  reserveUsd: number;
  volume24hUsd?: number;
}

async function megafilter(s: Services, query: Record<string, string | number>, allowListed = false): Promise<Candidate[]> {
  const r = await s.cg.get<PoolListResponse>("/pools/megafilter", {
    networks: "solana",
    pool_created_hour_max: RULE.maxAgeHours,
    include: "base_token",
    ...query,
  });
  if (!r.ok) {
    console.warn("megafilter failed", r.status, r.message);
    return [];
  }
  const tokens = new Map<string, TokenAttributes>();
  for (const inc of r.data.included ?? []) if (isToken(inc)) tokens.set(inc.attributes.address, inc.attributes);
  const out: Candidate[] = [];
  for (const p of r.data.data) {
    const mint = idToAddress(p.relationships?.base_token?.data?.id);
    const t = mint ? tokens.get(mint) : undefined;
    if (!mint || !t || (t.coingecko_coin_id && !allowListed)) continue;
    out.push({
      mint,
      symbol: t.symbol ?? "?",
      pool: p.attributes.address,
      dex: p.relationships?.dex?.data?.id ?? "unknown",
      createdAt: p.attributes.pool_created_at ?? "",
      reserveUsd: num(p.attributes.reserve_in_usd) ?? 0,
      volume24hUsd: num(p.attributes.volume_usd?.h24) ?? 0,
    });
  }
  return out;
}

interface History {
  peakClose: number;
  peakAt: string;
  lastClose: number;
  drawdownPct: number;
  removedUsd: number | null;
  removedPct: number | null;
}

async function history(s: Services, c: Candidate): Promise<History | null> {
  const o = await s.cg.ohlcv(c.pool, "hour", 336);
  if (!o.ok) return null;
  const list = [...(o.data.data?.attributes?.ohlcv_list ?? [])].sort((a, b) => a[0] - b[0]);
  if (list.length < 6) return null;
  // Skip the first candle: migration candles often open at the bonding-curve price.
  const closes = list.slice(1).map((r) => [r[0], r[4]] as const);
  const peak = closes.reduce((a, b) => (b[1] > a[1] ? b : a));
  const lastClose = closes[closes.length - 1]![1];
  let removedUsd: number | null = null;
  let removedPct: number | null = null;
  if (LIQUIDITY_EVENT_DEXES.has(c.dex)) {
    const ev = await s.cg.liquidityEvents(c.pool);
    if (ev.ok) {
      removedUsd = ev.data.data.filter((e) => e.attributes.kind === "remove").reduce((sum, e) => sum + (num(e.attributes.volume_in_usd) ?? 0), 0);
      removedPct = removedUsd > 0 ? (100 * removedUsd) / (removedUsd + c.reserveUsd) : 0;
    }
  }
  return {
    peakClose: peak[1],
    peakAt: new Date(peak[0] * 1000).toISOString().slice(0, 16) + "Z",
    lastClose,
    drawdownPct: peak[1] > 0 ? 100 * (1 - lastClose / peak[1]) : 0,
    removedUsd,
    removedPct,
  };
}

function priceShort(n: number): string {
  return n >= 1 ? `$${n.toFixed(2)}` : `$${n.toPrecision(3)}`;
}

async function label(env: Env): Promise<void> {
  const s = services(env);
  const entries: Entry[] = [];

  console.log("verifying established mints");
  for (const [mint, coinId] of ESTABLISHED) {
    const r = await s.cg.tokenInfo(mint);
    const a = r.ok ? r.data.data.attributes : null;
    if (!a || a.coingecko_coin_id !== coinId) {
      console.warn(`  skip ${mint}: expected ${coinId}, got ${a?.coingecko_coin_id ?? (r.ok ? "none" : r.status)}`);
      continue;
    }
    entries.push({ mint, symbol: a.symbol ?? "?", label: "established", reason: `CoinGecko coin \`${coinId}\`${a.gt_verified ? ", GeckoTerminal verified" : ""}` });
  }

  console.log("collecting candidates");
  const seen = new Map<string, Candidate>();
  const queries: Array<Record<string, string | number>> = [];
  for (const sort of ["h24_price_change_percentage_asc", "h24_volume_usd_desc", "h24_tx_count_desc"])
    for (let page = 1; page <= 3; page++) queries.push({ sort, page, pool_created_hour_min: RULE.minAgeHours, reserve_in_usd_min: 500 });
  for (const sort of ["h24_volume_usd_desc", "h24_tx_count_desc"])
    for (let page = 1; page <= 2; page++)
      queries.push({ sort, page, dexes: "pumpswap,meteora-damm-v2", pool_created_hour_min: RULE.rugMinAgeHours, reserve_in_usd_max: 500 });
  for (const q of queries) for (const c of await megafilter(s, q)) if (!seen.has(c.mint)) seen.set(c.mint, c);
  for (const pool of SEED_POOLS) {
    const r = await s.cg.pool(pool);
    if (!r.ok) continue;
    const mint = idToAddress(r.data.data.relationships?.base_token?.data?.id);
    const t = (r.data.included ?? []).find((x) => x.type === "token" && idToAddress(x.id) === mint)?.attributes as TokenAttributes | undefined;
    if (!mint || seen.has(mint) || t?.coingecko_coin_id) continue;
    const a = r.data.data.attributes;
    seen.set(mint, { mint, symbol: t?.symbol ?? "?", pool, dex: r.data.data.relationships?.dex?.data?.id ?? "unknown", createdAt: a.pool_created_at ?? "", reserveUsd: num(a.reserve_in_usd) ?? 0 });
  }
  console.log(`  ${seen.size} unlisted candidates`);

  const bad: Array<Entry & { deep: boolean; reserveUsd: number }> = [];
  for (const c of seen.values()) {
    const h = await history(s, c);
    if (!h) continue;
    const ageDays = Math.round((Date.now() - Date.parse(c.createdAt)) / 86_400_000);
    const where = `${c.dex} pool ${c.pool.slice(0, 6)}…, ${ageDays} d old`;
    let e: Entry | null = null;
    if (h.removedPct !== null && h.removedPct >= RULE.ruggedRemovedPct && (h.removedUsd ?? 0) >= RULE.ruggedMinUsd) {
      e = { mint: c.mint, symbol: c.symbol, label: "rugged", reason: `${usdShort(h.removedUsd!)} withdrawn from the ${where}, ${pctShort(h.removedPct)} of it; price ${pctShort(h.drawdownPct)} below its peak` };
    } else if (h.drawdownPct >= RULE.deadDrawdownPct) {
      e = { mint: c.mint, symbol: c.symbol, label: "dead", reason: `last hourly close ${priceShort(h.lastClose)} is ${pctShort(h.drawdownPct)} below its peak ${priceShort(h.peakClose)} (${h.peakAt}) on the ${where}` };
    }
    if (e) {
      bad.push({ ...e, deep: c.reserveUsd >= 10_000, reserveUsd: c.reserveUsd });
      console.log(`  ${e.label.padEnd(7)} ${c.symbol.padEnd(12)} ${e.reason}`);
    }
  }

  // Deterministic pick, one token per symbol and label: rugged ones (up to maxRugged), then dead ones whose pool still holds
  // >= $10k (deepest first, up to minDeep), then the rest, in discovery order.
  const pick: Entry[] = [];
  const symbols = new Set<string>();
  const add = (x: Entry & { deep: boolean; reserveUsd: number }) => {
    const sym = `${x.label}:${x.symbol.toLowerCase()}`;
    if (pick.length >= RULE.target || symbols.has(sym)) return;
    symbols.add(sym);
    pick.push({ mint: x.mint, symbol: x.symbol, label: x.label, reason: x.reason });
  };
  bad.filter((b) => b.label === "rugged").slice(0, RULE.maxRugged).forEach(add);
  bad.filter((b) => b.label === "dead" && b.deep).sort((a, b) => b.reserveUsd - a.reserveUsd).slice(0, RULE.minDeep).forEach(add);
  bad.filter((b) => b.label === "dead").forEach(add);

  const set: BacktestSet = { labelledAt: new Date().toISOString().replace(/\.\d+Z$/, "Z"), method: METHOD, entries: [...entries, ...pick] };
  writeFileSync(SET_FILE, JSON.stringify(set, null, 2) + "\n");
  console.log(`wrote ${set.entries.length} entries (${entries.length} established, ${pick.length} dead/rugged) to scripts/backtest-set.json; ${calls} API calls`);
}

// ---------------------------------------------------------------- run

const LEVELS: Array<Level | "ERROR"> = ["DANGER", "CAUTION", "NO_RED_FLAGS", "UNKNOWN", "ERROR"];

interface Result {
  entry: Entry;
  fast: VerdictResponse | { error: string };
  full: VerdictResponse | { error: string };
}

const levelOf = (v: Result["fast"]): Level | "ERROR" => ("error" in v ? "ERROR" : v.verdict.level);
const headlineOf = (v: Result["fast"]): string => ("error" in v ? v.error : v.verdict.headline);

function flagged(v: Result["fast"]): string {
  if ("error" in v) return "";
  return v.signals
    .filter((x) => x.severity === "danger" || x.severity === "warn")
    .map((x) => `${x.id}${x.severity === "danger" ? "!" : ""}`)
    .join(", ");
}

/** Signals that tell a buyer the token is not the famous one it is named after. */
const COPYCAT_SIGNALS = new Set(["borrowed_name", "impersonation"]);

/** The verdict says the token is not the famous token whose name it uses (any severity but ok). */
function namesCopycat(v: Result["fast"]): boolean {
  return !("error" in v) && v.signals.some((x) => COPYCAT_SIGNALS.has(x.id) && x.severity !== "ok");
}

/**
 * A result is a hit when established and young-healthy tokens are not DANGER and dead/rugged ones are DANGER or
 * CAUTION. (CAUTION on a young-healthy token is a hit but not a clean one; the tables show how many.) A copycat is a
 * hit when the verdict is not NO_RED_FLAGS or says it is not the famous token (`borrowed_name`, `impersonation`).
 */
function hit(label: Label, v: Result["fast"]): boolean {
  const level = levelOf(v);
  if (label === "established" || label === "young-healthy") return level === "NO_RED_FLAGS" || level === "CAUTION";
  if (label === "copycat") return level === "DANGER" || level === "CAUTION" || namesCopycat(v);
  return level === "DANGER" || level === "CAUTION";
}

const ROWS: Label[] = ["established", "young-healthy", "copycat", "dead", "rugged"];

function confusion(results: Result[], depth: "fast" | "full"): string {
  const used = LEVELS.filter((l) => results.some((r) => levelOf(r[depth]) === l));
  const lines = [`| label \\ level | ${used.join(" | ")} | hit rate |`, `|---|${used.map(() => "---:").join("|")}|---:|`];
  for (const label of ROWS) {
    const rs = results.filter((r) => r.entry.label === label);
    if (!rs.length) continue;
    const hits = rs.filter((r) => hit(label, r[depth])).length;
    lines.push(`| ${label} (${rs.length}) | ${used.map((l) => rs.filter((r) => levelOf(r[depth]) === l).length).join(" | ")} | ${hits}/${rs.length} |`);
  }
  return lines.join("\n");
}

/** Token names too offensive to print in the docs, as they are shown there instead. */
const MASKED: Array<[RegExp, string]> = [
  [/P=NIS/gi, "P\\*\\*S"],
  [/Shitcoin/gi, "Sh\\*tcoin"],
  [/BUTTPLUG/gi, "BUTT\\*\\*\\*\\*"],
  [/SATOSHIT/gi, "SATOSH\\*T"],
];

function mask(s: string): string {
  return MASKED.reduce((out, [re, to]) => out.replace(re, to), s);
}

function md(s: string): string {
  return mask(s).replace(/&amp;/g, "&").replace(/\|/g, "\\|");
}

/** "a/b (x%)" of results at `depth` that are DANGER, among those with one of `labels`. */
function dangerRate(results: Result[], labels: Label[], depth: "fast" | "full"): string {
  const rs = results.filter((r) => labels.includes(r.entry.label));
  const n = rs.filter((r) => levelOf(r[depth]) === "DANGER").length;
  return `${n}/${rs.length} (${rs.length ? Math.round((100 * n) / rs.length) : 0}%)`;
}

/** How many of the dead/rugged tokens a signal flags as danger at full depth. */
function dangerCount(results: Result[], id: string): number {
  return results.filter((r) => (r.entry.label === "dead" || r.entry.label === "rugged") && !("error" in r.full) && r.full.signals.some((x) => x.id === id && x.severity === "danger")).length;
}

/** BACKTEST_NO_PRICE=1: grade without the signals computed from the price history the "dead" label is drawn from. */
const NO_PRICE = process.env.BACKTEST_NO_PRICE === "1";

/** Takes drawdown, price_crash and price_spike out of the engine's signal lists (this process only). */
function disablePriceSignals(): void {
  const price: unknown[] = [drawdown, priceCrash, priceSpike];
  for (const list of [FAST_SIGNALS, FULL_SIGNALS] as unknown[][])
    for (let i = list.length - 1; i >= 0; i--) if (price.includes(list[i])) list.splice(i, 1);
}

async function run(env: Env): Promise<void> {
  if (!existsSync(SET_FILE)) throw new Error("No scripts/backtest-set.json: run `pnpm backtest -- --label` first");
  if (NO_PRICE) disablePriceSignals();
  const set = JSON.parse(readFileSync(SET_FILE, "utf8")) as BacktestSet;
  // One engine per batch: each batch is replayed at the clock it was first graded at (BACKTEST_NOW).
  const perBatch = new Map<string, Services>();
  // BACKTEST_ONLY=v2 (or "first") grades one batch, e.g. to record its answers; the doc is only written for all.
  const only = process.env.BACKTEST_ONLY;
  const results: Result[] = [];
  for (const entry of set.entries) {
    const batch = entry.batch ?? "";
    if (only && (only === "first" ? batch !== "" : batch !== only)) continue;
    if (!perBatch.has(batch)) perBatch.set(batch, services(env, batch));
    const s = perBatch.get(batch)!;
    let fast: Result["fast"];
    let full: Result["full"];
    try {
      // As in production: both depths graded on one snapshot of the token (the full level never below the fast one).
      const v = await computeVerdicts(s, entry.mint, "full");
      fast = v.fast;
      full = v.full ?? { error: "no full verdict" };
    } catch (e) {
      fast = full = { error: (e as Error)?.message ?? String(e) };
    }
    results.push({ entry, fast, full });
    console.log(`${entry.label.padEnd(13)} ${mask(entry.symbol).padEnd(12)} fast ${levelOf(fast).padEnd(12)} full ${levelOf(full).padEnd(12)} ${headlineOf(full)}`);
  }
  const ranAt = process.env.BACKTEST_RAN_AT ?? new Date().toISOString().replace(/\.\d+Z$/, "Z");
  if (NO_PRICE) console.log(noPriceSummary(results));
  else if (!only) writeFileSync(DOC_FILE, render(set, results, ranAt));
  if (process.env.BACKTEST_OUT) writeFileSync(process.env.BACKTEST_OUT, JSON.stringify(results, null, 1));
  console.log(`${only || NO_PRICE ? "graded" : "wrote docs/backtest.md"}; ${calls} API calls, ${replayed} replayed from BACKTEST_CACHE`);
}

const batchName = (r: Result) => (r.entry.batch ? `·${r.entry.batch}` : "");

/** BACKTEST_NO_PRICE report: confusion tables and DANGER rates without drawdown, price_crash and price_spike. */
function noPriceSummary(results: Result[]): string {
  const rate = (labels: Label[], depth: "fast" | "full") => dangerRate(results, labels, depth);
  return [
    "Without drawdown, price_crash and price_spike (BACKTEST_NO_PRICE=1):",
    "",
    "Fast:",
    confusion(results, "fast"),
    "",
    "Full:",
    confusion(results, "full"),
    "",
    `DANGER rate: dead fast ${rate(["dead"], "fast")}, full ${rate(["dead"], "full")}; rugged fast ${rate(["rugged"], "fast")}, full ${rate(["rugged"], "full")}; ` +
      `dead + rugged fast ${rate(["dead", "rugged"], "fast")}, full ${rate(["dead", "rugged"], "full")}; ` +
      `established + young-healthy fast ${rate(["established", "young-healthy"], "fast")}, full ${rate(["established", "young-healthy"], "full")}.`,
  ].join("\n");
}

function exitOf(v: Result["fast"]): string {
  return "error" in v || v.exit.impactPct1000 === null ? "" : `${v.exit.impactPct1000}%`;
}

function render(set: BacktestSet, results: Result[], ranAt: string): string {
  const misses = results.filter((r) => !hit(r.entry.label, r.full) || !hit(r.entry.label, r.fast));
  const notes = existsSync(NOTES_FILE) ? readFileSync(NOTES_FILE, "utf8").trim() : "";
  const count = (label: Label) => results.filter((r) => r.entry.label === label).length;
  const hits = (rs: Result[], depth: "fast" | "full") => rs.filter((r) => hit(r.entry.label, r[depth])).length;
  const first = results.filter((r) => !r.entry.batch);
  const v2 = results.filter((r) => r.entry.batch === "v2");
  const copy = results.filter((r) => r.entry.label === "copycat");
  const clocks = process.env.BACKTEST_NOW ? `, engine clock fixed per batch (\`BACKTEST_NOW=${process.env.BACKTEST_NOW}\`)` : "";
  const data =
    replayed > 0
      ? `CoinGecko Pro (Analyst) answers recorded live and replayed from \`BACKTEST_CACHE\` (${replayed} replayed, ${calls} fetched now)${clocks}`
      : "live CoinGecko Pro (Analyst) data";
  const healthy: Label[] = ["established", "young-healthy"];
  const bad: Label[] = ["dead", "rugged"];
  const rates = (rs: Result[]) =>
    `established + young-healthy fast ${dangerRate(rs, healthy, "fast")}, full ${dangerRate(rs, healthy, "full")}; dead + rugged fast ${dangerRate(rs, bad, "fast")}, full ${dangerRate(rs, bad, "full")}`;
  const tables = (title: string, rs: Result[]) =>
    rs.length
      ? `### ${title} (${rs.length} tokens)\n\nFast (token + info, what lists and the first screen show):\n\n${confusion(rs, "fast")}\n\nFull (all signals, Analyst endpoints included):\n\n${confusion(rs, "full")}\n`
      : "";
  return `# Verdict backtest

Generated by \`worker/scripts/backtest.ts\` (\`pnpm backtest\`). First set labelled ${set.labelledAt}${set.v2LabelledAt ? `, v2 batch labelled ${set.v2LabelledAt}` : ""}; engine run ${ranAt}, ${data}.
${count("established")} established tokens, ${count("young-healthy")} young-healthy ones, ${count("copycat")} copycats, ${count("dead")} dead and ${count("rugged")} rugged ones (${first.length} in the first set, ${v2.length} in the v2 batch). Hits: fast ${hits(results, "fast")}/${results.length}, full ${hits(results, "full")}/${results.length} (first set: fast ${hits(first, "fast")}, full ${hits(first, "full")} of ${first.length}; v2: fast ${hits(v2, "fast")}, full ${hits(v2, "full")} of ${v2.length}).

A **hit** is an established or young-healthy token that is not \`DANGER\`, a dead/rugged token that is \`DANGER\` or \`CAUTION\`, or a copycat whose verdict is not \`NO_RED_FLAGS\` or says it is not the famous token (\`borrowed_name\` or \`impersonation\`, any severity but ok).
\`NO_RED_FLAGS\` on a dead/rugged token, \`DANGER\` on an established or young-healthy one, or a silent \`NO_RED_FLAGS\` on a copycat is a miss.
Full is never below fast (contract v1.2): full was higher than fast for ${results.filter((r) => levelOf(r.full) !== levelOf(r.fast)).length} of ${results.length} tokens.
\`DANGER\` rate, all: ${rates(results)}. First set: ${rates(first)}. v2: ${rates(v2)}.
${copy.length ? `Copycats: the verdict names the famous token on ${copy.filter((r) => namesCopycat(r.fast)).length}/${copy.length} at fast depth and ${copy.filter((r) => namesCopycat(r.full)).length}/${copy.length} at full depth.\n` : ""}On the ${count("dead") + count("rugged")} dead and rugged tokens at full depth, \`drawdown\` is danger on ${dangerCount(results, "drawdown")} and \`price_crash\` on ${dangerCount(results, "price_crash")}.

## Method

- **Established**: well-known Solana tokens; each mint was checked against \`tokens/{mint}/info\` (its CoinGecko coin id must match).
- **Dead / rugged**: ${set.method}
${set.youngMethod ? `- **Young-healthy** (control group, labelled ${set.youngLabelledAt}): ${set.youngMethod}\n` : ""}${set.v2Method ? `- **v2 batch** (labelled ${set.v2LabelledAt}, marked ·v2 below): ${set.v2Method}\n` : ""}- The engine is the production code (\`computeVerdicts\`): one snapshot of each token (token + info, plus the coin record when needed) graded at \`depth=fast\`, then the full-depth facts added and graded at \`depth=full\`, with \`CG_ANALYST=1\` — exactly what the API serves for a full check and the fast check cached with it.
- The labelled set is frozen in \`worker/scripts/backtest-set.json\`; re-running \`pnpm backtest\` re-grades the same tokens on fresh data, \`pnpm backtest -- --label\` draws a new set.

## Confusion

${tables("All", results)}
${tables("First set", first)}
${tables("v2 batch", v2)}
## Results

| token | label | fast | full | full headline | exit $1k | warn / danger(!) signals (full) |
|---|---|---|---|---|---:|---|
${results
  .map((r) => `| ${md(r.entry.symbol)} \`${r.entry.mint.slice(0, 6)}…\` | ${r.entry.label}${batchName(r)} | ${levelOf(r.fast)} | ${levelOf(r.full)} | ${md(headlineOf(r.full))} | ${exitOf(r.full)} | ${flagged(r.full)} |`)
  .join("\n")}

## Labelled set

| mint | symbol | label | reason |
|---|---|---|---|
${set.entries.map((e) => `| \`${e.mint}\` | ${md(e.symbol)} | ${e.label}${e.batch ? `·${e.batch}` : ""} | ${md(e.reason)} |`).join("\n")}

## Misses (${misses.length})

${misses.length ? misses.map((r) => `- **${md(r.entry.symbol)}** (${r.entry.label}${batchName(r)}): fast ${levelOf(r.fast)}, full ${levelOf(r.full)}. ${md(headlineOf(r.full))}. Flagged: ${flagged(r.full) || "nothing"}.`).join("\n") : "None."}
${notes ? `\n${mask(notes)}\n` : ""}`;
}

// ---------------------------------------------------------------- young-healthy control group

async function labelYoung(env: Env): Promise<void> {
  const set = JSON.parse(readFileSync(SET_FILE, "utf8")) as BacktestSet;
  const s = services(env);
  const have = new Set(set.entries.map((e) => e.mint));
  const seen = new Map<string, Candidate>();
  const base = { pool_created_hour_min: YOUNG.minAgeHours, pool_created_hour_max: YOUNG.maxAgeHours, reserve_in_usd_min: YOUNG.minReserveUsd };
  const queries: Array<Record<string, string | number>> = [];
  for (const page of [1, 2, 3]) for (const sort of ["h24_tx_count_desc", "h24_volume_usd_desc"]) queries.push({ ...base, sort, page });
  for (const q of queries) for (const c of await megafilter(s, q)) if (!seen.has(c.mint) && !have.has(c.mint)) seen.set(c.mint, c);
  // Wider pass: the lists above are dominated by concentrated-liquidity pools held flat and bot-run staircases.
  const wide = { pool_created_hour_min: YOUNG.minAgeHours, pool_created_hour_max: YOUNG.wide.maxAgeHours, reserve_in_usd_min: YOUNG.wide.minReserveUsd, dexes: "pumpswap" };
  for (const page of [1, 2])
    for (const c of await megafilter(s, { ...wide, sort: "h24_tx_count_desc", page }, true)) if (!seen.has(c.mint) && !have.has(c.mint)) seen.set(c.mint, c);
  console.log(`  ${seen.size} young candidates`);
  const picked: Entry[] = [];
  const symbols = new Set<string>();
  let checked = 0;
  for (const c of seen.values()) {
    if (picked.length >= YOUNG.target || checked >= YOUNG.maxHistoryChecks) break;
    if (symbols.has(c.symbol.toLowerCase())) continue;
    if (c.reserveUsd < YOUNG.wide.minReserveUsd || (c.volume24hUsd ?? 0) < YOUNG.wide.minVolume24hUsd) continue;
    if (/clmm|whirlpool|orca|dlmm/.test(c.dex)) continue; // held-flat concentrated pools (see above)
    checked++;
    const o = await s.cg.ohlcv(c.pool, "hour", 240);
    if (!o.ok) continue;
    const list = [...(o.data.data?.attributes?.ohlcv_list ?? [])].sort((a, b) => a[0] - b[0]);
    if (list.length < YOUNG.minAgeHours / 2) continue;
    const closes = list.slice(1).map((r) => r[4]);
    const peak = Math.max(...closes);
    const last = closes[closes.length - 1]!;
    const drawdown = peak > 0 ? 100 * (1 - last / peak) : 100;
    const since = list[list.length - 1]![0] - 72 * 3600;
    const active = list.filter((r) => r[0] > since && r[5] > 0).length;
    const last72 = list.filter((r) => r[0] > since);
    const down = last72.filter((r) => r[4] < r[1]).length;
    const rets = last72.slice(1).map((r, i) => Math.log(r[4] / last72[i]![4])).filter(Number.isFinite);
    const volPct = rets.length ? 100 * Math.sqrt(rets.reduce((a, x) => a + x * x, 0) / rets.length) : 0;
    const ageDays = Math.round((Date.now() - Date.parse(c.createdAt)) / 86_400_000);
    if (drawdown > YOUNG.maxDrawdownPct || active < YOUNG.minActiveHours72 || volPct < YOUNG.minHourlyVolPct || down < YOUNG.minDownCandles72) {
      console.log(`  skip    ${c.symbol.padEnd(12)} drawdown ${pctShort(drawdown)}, ${active}/72 active hours, hourly vol ${pctShort(volPct)}, ${down}/72 down`);
      continue;
    }
    symbols.add(c.symbol.toLowerCase());
    const e: Entry = {
      mint: c.mint,
      symbol: c.symbol,
      label: "young-healthy",
      reason: `${c.dex} pool ${c.pool.slice(0, 6)}…, ${ageDays} d old, ${usdShort(c.reserveUsd)} reserve, ${usdShort(c.volume24hUsd ?? 0)} 24 h volume; last close ${pctShort(drawdown)} below its peak, traded in ${active} of the last 72 hours, hourly volatility ${pctShort(volPct)}, ${down}/72 candles down`,
    };
    picked.push(e);
    console.log(`  young   ${c.symbol.padEnd(12)} ${e.reason}`);
  }
  const out: BacktestSet = {
    ...set,
    youngLabelledAt: new Date().toISOString().replace(/\.\d+Z$/, "Z"),
    youngMethod: YOUNG_METHOD,
    entries: [...set.entries.filter((e) => e.label !== "young-healthy"), ...picked],
  };
  writeFileSync(SET_FILE, JSON.stringify(out, null, 2) + "\n");
  console.log(`added ${picked.length} young-healthy tokens; ${calls} API calls`);
}

// ---------------------------------------------------------------- v2 batch (2026-12-10)

/** Rules of the v2 batch. Like the first set, labels come from price, reserve and name history, not from signals. */
const V2 = {
  /** (a) fresh launches that died or were pulled: pool created 1–7 days before labelling. */
  fresh: {
    minAgeHours: 24,
    maxAgeHours: 168,
    dexes: "pumpswap,pump-fun,raydium,raydium-launchlab,meteora-damm-v2",
    /** dead: last hourly close at least this far below the highest close (first candle skipped)... */
    deadDrawdownPct: 90,
    /** ...and liquidity gone: the pool's listed reserve below this. */
    goneReserveUsd: 5_000,
    /** rugged: withdrawals >= 50% of the pool and >= $5k (liquidity_events), reserve below goneReserveUsd. */
    ruggedRemovedPct: 50,
    ruggedMinUsd: 5_000,
    maxHistoryChecks: 110,
    maxRugged: 6,
    target: 18,
  },
  /** (b) young tokens still alive: pool 3–30 days old (same liveness rules as the first young-healthy group). */
  young: {
    minAgeHours: 72,
    maxAgeHours: 720,
    /** Constant-product pools first, then concentrated ones (held-flat pools fail the two-way movement rule). */
    dexes: ["pumpswap,raydium,meteora-damm-v2", "raydium-clmm,meteora,orca"],
    minReserveUsd: 20_000,
    minVolume24hUsd: 10_000,
    sorts: ["h24_tx_count_desc", "h24_volume_usd_desc", "h6_trending", "h24_trending", "h1_trending", "h24_price_change_percentage_desc"],
    maxHistoryChecks: 150,
    target: 16,
  },
  /** (c) tokens using a famous token's name or ticker (`src/verdict/famous.ts`) with another mint. */
  copycat: {
    queries: ["bonk", "jup", "wif", "pengu", "trump", "popcat", "fartcoin", "pnut", "melania", "usdc", "pyth", "jito", "moodeng", "chillguy"],
    perQuery: 2,
    /** Listed pool reserve at least this: a token a buyer can actually find and buy. */
    minReserveUsd: 1_000,
    target: 16,
  },
} as const;

/** Copycat cases named in the review of 2026-12-10: SAVIOUR (Bonk's name and logo), BonkEarn and Let's BONK (possibly legit). */
const V2_NAMED_COPYCATS = ["5Htub56zFC6gyp4UKKjEb21JTSrWheHbNwbxmXedbonk", "CKfatsPMUf8SkiURsDXs7eK6GWb4Jsd6UDbs7twMCWxo", "CDBdbNqmrLu1PcgjrFG52yxg71QnFhBZcUE6PSFdbonk"];

/** (d) more established tokens: [mint, expected CoinGecko coin id or null = any coin id]. */
const V2_ESTABLISHED: Array<[string, string | null]> = [
  ["FUAfBo2jgks6gB4Z4LfZkqSZgzNucisEHqnNebaRxM1P", null], // MELANIA
  ["2qEHjDLDLbuBgRYvsxhc5D6uDWAivNFZGan56P1tpump", null], // PNUT
  ["CzLSujWBLFsSjncfkh59rUFqvafWcY5tzedWJSuypump", null], // GOAT
  ["ED5nyyWEzpPPiWimP8vYm7sD7TD3LAt3Q3gRTWHzPJBY", null], // MOODENG
  ["63LfDmNb3MQ8mw9MtZ2To9bEA2M71kZUUGq5tiJxcqj9", null], // GIGA
  ["jupSoLaHXQiZZTSfEWMTRRgpnyFm8f6sZdosWBjx93v", null], // JupSOL
  ["hntyVP6YFm1Hg25TN9WGLqM12b8TQmcknKrdu1oxWux", null], // HNT
  ["KMNo3nJsBXfcpJTVhZcXLW7RmTwTt4GVFE7suUBo9sS", null], // KMNO
  ["85VBFQZC9TZkfaptBWjvUw7YbZjy52A6mjtPGjstQAmQ", null], // W
  ["SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3", null], // SKR
];

const V2_METHOD = `Labelled in one pass on 2026-12-10 (\`pnpm backtest -- --label-v2\`), none of these tokens is in the first set. (a) **Fresh dead / rugged**: unlisted tokens from \`/onchain/pools/megafilter\` whose pool on PumpSwap, pump.fun, Raydium (AMM, LaunchLab) or Meteora DAMM v2 was created ${V2.fresh.minAgeHours / 24}–${V2.fresh.maxAgeHours / 24} days before labelling (sorted by 24 h price change ascending; and, with reserve ≤ ${usdShort(V2.fresh.goneReserveUsd)}, by 24 h volume and 24 h transactions). Each candidate's hourly OHLCV (and, for PumpSwap and DAMM v2, its liquidity events) is read. **Rugged**: withdrawals total ≥ ${V2.fresh.ruggedRemovedPct}% of the pool and ≥ ${usdShort(V2.fresh.ruggedMinUsd)}, and the listed reserve is now below ${usdShort(V2.fresh.goneReserveUsd)} (a pulled pool needs no price fall: nothing trades). **Dead**: last hourly close ≥ ${V2.fresh.deadDrawdownPct}% below the highest close (first candle skipped) and listed reserve below ${usdShort(V2.fresh.goneReserveUsd)}. Up to ${V2.fresh.maxRugged} rugged, ${V2.fresh.target} in all, one per symbol. (b) **Young-healthy**: tokens (CoinGecko-listed allowed) whose pool (PumpSwap, Raydium AMM or CLMM, Meteora DAMM v2 or DLMM, Orca; concentrated pools held flat fail the two-way movement rule below) is ${V2.young.minAgeHours / 24}–${V2.young.maxAgeHours / 24} days old with reserve ≥ ${usdShort(V2.young.minReserveUsd)} and 24 h volume ≥ ${usdShort(V2.young.minVolume24hUsd)} (megafilter sorted by ${V2.young.sorts.join(", ")}, 5 pages each), passing the first set's liveness rules on the last 10 days of hourly candles: traded in ≥ ${YOUNG.minActiveHours72} of the last 72 hours, last close at most ${YOUNG.maxDrawdownPct}% below the highest, hourly volatility ≥ ${YOUNG.minHourlyVolPct}% and ≥ ${YOUNG.minDownCandles72}/72 candles closing down. Tokens borrowing a famous name are left to (c). Up to ${V2.young.target}, one per symbol. (c) **Copycat**: for each of the queries ${V2.copycat.queries.map((q) => `"${q}"`).join(", ")}, \`/onchain/search/pools\` (first page); a base token is a copycat when its name or ticker contains a famous token's name or ticker as whole words, or equals it without spaces (the list in \`worker/src/verdict/famous.ts\`), its mint is not that token's, and its pool lists ≥ ${usdShort(V2.copycat.minReserveUsd)}. Up to ${V2.copycat.perQuery} per query in result order, one per symbol, plus three cases named in the review (SAVIOUR "Bonk Level Saviour", which uses Bonk's logo; BonkEarn and Let's BONK, possibly legit Bonk-ecosystem tokens). The copycat label is the same name rule the \`borrowed_name\` signal uses, so this group measures what a buyer is told about such tokens (level, and whether the verdict says it is not the real token), not whether the rule is right. (d) **Established**: ${V2_ESTABLISHED.length} more well-known Solana tokens, each checked to carry a CoinGecko coin id.`;

async function labelV2(env: Env): Promise<void> {
  const set = JSON.parse(readFileSync(SET_FILE, "utf8")) as BacktestSet;
  const s = services(env);
  const first = set.entries.filter((e) => e.batch !== "v2");
  const have = new Set(first.map((e) => e.mint));
  const symbols = new Set(first.map((e) => `${e.label}:${e.symbol.toLowerCase()}`));
  const out: Entry[] = [];
  const add = (e: Entry): boolean => {
    const key = `${e.label}:${e.symbol.toLowerCase()}`;
    if (have.has(e.mint) || symbols.has(key)) return false;
    have.add(e.mint);
    symbols.add(key);
    out.push({ ...e, batch: "v2" });
    console.log(`  ${e.label.padEnd(13)} ${e.symbol.padEnd(12)} ${e.reason}`);
    return true;
  };

  // (d) established
  console.log("established");
  for (const [mint, coinId] of V2_ESTABLISHED) {
    const r = await s.cg.tokenInfo(mint);
    const a = r.ok ? r.data.data.attributes : null;
    const id = a?.coingecko_coin_id;
    if (!a || !id || (coinId && id !== coinId)) {
      console.warn(`  skip ${mint}: coin id ${id ?? (r.ok ? "none" : r.status)}`);
      continue;
    }
    add({ mint, symbol: a.symbol ?? "?", label: "established", group: "established", reason: `CoinGecko coin \`${id}\`${a.gt_verified ? ", GeckoTerminal verified" : ""}` });
  }

  // (c) copycats
  console.log("copycats");
  const copy = (mint: string, name: string, symbol: string, why: string, group: string) => {
    const b = famousBorrowed(mint, name, symbol);
    if (!b) return false;
    return add({ mint, symbol, label: "copycat", group, reason: `"${name}" (${symbol}) uses ${b.famous.symbol}'s name ("${b.term}"), mint is not ${b.famous.symbol}'s ${b.famous.mint.slice(0, 6)}…; ${why}` });
  };
  for (const mint of V2_NAMED_COPYCATS) {
    const r = await s.cg.tokenInfo(mint);
    const a = r.ok ? r.data.data.attributes : null;
    if (!a) continue;
    copy(mint, a.name ?? "", a.symbol ?? "?", `named in the review${a.coingecko_coin_id ? `, CoinGecko coin \`${a.coingecko_coin_id}\`` : ""}`, "named");
  }
  for (const q of V2.copycat.queries) {
    const r = await s.cg.searchPools(q);
    if (!r.ok) continue;
    const tokens = new Map<string, TokenAttributes>();
    for (const inc of r.data.included ?? []) if (isToken(inc)) tokens.set(inc.attributes.address, inc.attributes);
    let taken = 0;
    for (const p of r.data.data) {
      if (taken >= V2.copycat.perQuery || out.filter((e) => e.label === "copycat").length >= V2.copycat.target) break;
      const mint = idToAddress(p.relationships?.base_token?.data?.id);
      const t = mint ? tokens.get(mint) : undefined;
      const reserve = num(p.attributes.reserve_in_usd) ?? 0;
      if (!mint || !t || reserve < V2.copycat.minReserveUsd) continue;
      const age = p.attributes.pool_created_at ? Math.round((Date.now() - Date.parse(p.attributes.pool_created_at)) / 86_400_000) : null;
      const why = `search "${q}", ${p.relationships?.dex?.data?.id ?? "?"} pool ${p.attributes.address.slice(0, 6)}…, ${age ?? "?"} d old, ${usdShort(reserve)} listed reserve${t.coingecko_coin_id ? `, CoinGecko coin \`${t.coingecko_coin_id}\`` : ""}`;
      if (copy(mint, t.name ?? "", t.symbol ?? "?", why, `search:${q}`)) taken++;
    }
  }

  // (b) young tokens up to 30 days
  console.log("young");
  const youngSeen = new Map<string, Candidate>();
  for (const dexes of V2.young.dexes) {
    const ybase = { pool_created_hour_min: V2.young.minAgeHours, pool_created_hour_max: V2.young.maxAgeHours, reserve_in_usd_min: V2.young.minReserveUsd, dexes };
    for (const sort of V2.young.sorts)
      for (const page of [1, 2, 3, 4, 5]) for (const c of await megafilter(s, { ...ybase, sort, page }, true)) if (!youngSeen.has(c.mint) && !have.has(c.mint)) youngSeen.set(c.mint, c);
  }
  console.log(`  ${youngSeen.size} young candidates`);
  let checked = 0;
  for (const c of youngSeen.values()) {
    if (out.filter((e) => e.label === "young-healthy").length >= V2.young.target || checked >= V2.young.maxHistoryChecks) break;
    if (c.reserveUsd < V2.young.minReserveUsd || (c.volume24hUsd ?? 0) < V2.young.minVolume24hUsd) continue;
    if (symbols.has(`young-healthy:${c.symbol.toLowerCase()}`)) continue;
    if (famousBorrowed(c.mint, null, c.symbol)) continue;
    checked++;
    const o = await s.cg.ohlcv(c.pool, "hour", 240);
    if (!o.ok) continue;
    const list = [...(o.data.data?.attributes?.ohlcv_list ?? [])].sort((a, b) => a[0] - b[0]);
    if (list.length < V2.young.minAgeHours / 2) continue;
    const closes = list.slice(1).map((r) => r[4]);
    const peak = Math.max(...closes);
    const last = closes[closes.length - 1]!;
    const drawdown = peak > 0 ? 100 * (1 - last / peak) : 100;
    const since = list[list.length - 1]![0] - 72 * 3600;
    const last72 = list.filter((r) => r[0] > since);
    const active = last72.filter((r) => r[5] > 0).length;
    const down = last72.filter((r) => r[4] < r[1]).length;
    const rets = last72.slice(1).map((r, i) => Math.log(r[4] / last72[i]![4])).filter(Number.isFinite);
    const volPct = rets.length ? 100 * Math.sqrt(rets.reduce((a, x) => a + x * x, 0) / rets.length) : 0;
    const ageDays = Math.round((Date.now() - Date.parse(c.createdAt)) / 86_400_000);
    if (drawdown > YOUNG.maxDrawdownPct || active < YOUNG.minActiveHours72 || volPct < YOUNG.minHourlyVolPct || down < YOUNG.minDownCandles72) {
      console.log(`  skip    ${c.symbol.padEnd(12)} ${ageDays} d, drawdown ${pctShort(drawdown)}, ${active}/72 active hours, hourly vol ${pctShort(volPct)}, ${down}/72 down`);
      continue;
    }
    add({
      mint: c.mint,
      symbol: c.symbol,
      label: "young-healthy",
      group: "young-30d",
      reason: `${c.dex} pool ${c.pool.slice(0, 6)}…, ${ageDays} d old, ${usdShort(c.reserveUsd)} reserve, ${usdShort(c.volume24hUsd ?? 0)} 24 h volume; last close ${pctShort(drawdown)} below its peak, traded in ${active} of the last 72 hours, hourly volatility ${pctShort(volPct)}, ${down}/72 candles down`,
    });
  }

  // (a) fresh dead / rugged launches
  console.log("fresh dead / rugged");
  const fresh = new Map<string, Candidate>();
  const fbase = { pool_created_hour_min: V2.fresh.minAgeHours, pool_created_hour_max: V2.fresh.maxAgeHours, dexes: V2.fresh.dexes };
  const fq: Array<Record<string, string | number>> = [];
  for (const page of [1, 2, 3]) fq.push({ ...fbase, sort: "h24_price_change_percentage_asc", page });
  for (const sort of ["h24_volume_usd_desc", "h24_tx_count_desc"]) for (const page of [1, 2]) fq.push({ ...fbase, sort, page, reserve_in_usd_max: V2.fresh.goneReserveUsd });
  for (const q of fq) for (const c of await megafilter(s, q)) if (!fresh.has(c.mint) && !have.has(c.mint)) fresh.set(c.mint, c);
  console.log(`  ${fresh.size} fresh candidates`);
  const bad: Entry[] = [];
  const badSyms = new Set<string>();
  checked = 0;
  for (const c of fresh.values()) {
    if (checked >= V2.fresh.maxHistoryChecks) break;
    if (c.reserveUsd >= V2.fresh.goneReserveUsd || badSyms.has(c.symbol.toLowerCase())) continue;
    checked++;
    const h = await history(s, c);
    if (!h) continue;
    const ageDays = ((Date.now() - Date.parse(c.createdAt)) / 86_400_000).toFixed(1);
    const where = `${c.dex} pool ${c.pool.slice(0, 6)}…, ${ageDays} d old, ${usdShort(c.reserveUsd)} listed reserve now`;
    let e: Entry | null = null;
    if (h.removedPct !== null && h.removedPct >= V2.fresh.ruggedRemovedPct && (h.removedUsd ?? 0) >= V2.fresh.ruggedMinUsd)
      e = { mint: c.mint, symbol: c.symbol, label: "rugged", group: "fresh", reason: `${usdShort(h.removedUsd!)} withdrawn from the ${where}, ${pctShort(h.removedPct)} of it; price ${pctShort(h.drawdownPct)} below its peak` };
    else if (h.drawdownPct >= V2.fresh.deadDrawdownPct)
      e = { mint: c.mint, symbol: c.symbol, label: "dead", group: "fresh", reason: `last hourly close ${priceShort(h.lastClose)} is ${pctShort(h.drawdownPct)} below its peak ${priceShort(h.peakClose)} (${h.peakAt}) on the ${where}` };
    else console.log(`  alive?  ${c.symbol.padEnd(12)} drawdown ${pctShort(h.drawdownPct)}, removed ${h.removedPct === null ? "n/a" : pctShort(h.removedPct)}`);
    if (e) {
      bad.push(e);
      badSyms.add(c.symbol.toLowerCase());
    }
  }
  bad.filter((b) => b.label === "rugged").slice(0, V2.fresh.maxRugged).forEach(add);
  for (const b of bad.filter((x) => x.label === "dead")) {
    if (out.filter((e) => e.group === "fresh").length >= V2.fresh.target) break;
    add(b);
  }

  const next: BacktestSet = { ...set, v2LabelledAt: new Date().toISOString().replace(/\.\d+Z$/, "Z"), v2Method: V2_METHOD, entries: [...set.entries.filter((e) => e.batch !== "v2"), ...out] };
  writeFileSync(SET_FILE, JSON.stringify(next, null, 2) + "\n");
  const n = (l: Label) => out.filter((e) => e.label === l).length;
  console.log(`added ${out.length} v2 entries: ${n("established")} established, ${n("young-healthy")} young-healthy, ${n("copycat")} copycat, ${n("dead")} dead, ${n("rugged")} rugged; ${calls} API calls`);
}

const env = loadEnv();
if (process.argv.includes("--label")) await label(env);
else if (process.argv.includes("--label-young")) await labelYoung(env);
else if (process.argv.includes("--label-v2")) await labelV2(env);
else await run(env);
