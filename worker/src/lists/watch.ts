import { MULTI_MAX } from "../coingecko/client";
import { idToAddress } from "../coingecko/types";
import { WRITE_RESERVE } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { isoNow, num } from "../lib/num";
import type { Services } from "../services";
import { PARTIAL_HEADLINE } from "../verdict/engine";
import { getCachedVerdict } from "../verdict/service";
import type { Level } from "../verdict/types";
import { holdBack } from "./budget";
import { isPartial, LEVEL_CONCURRENCY, mapLimit } from "./items";

export const WATCH_MAX = 50;
/** Fresh verdicts per request; the rest return their last known level and are picked up next time. */
export const WATCH_RECOMPUTE_MAX = 10;
/**
 * A watch verdict older than this is recomputed even when the market did not move: authority, honeypot and
 * liquidity changes do not always move the price or the total reserve first.
 */
export const WATCH_STALE_SEC = 3600;
/** Relative moves since the last verdict that trigger a recompute. */
export const WATCH_RESERVE_MOVE = 0.2;
export const WATCH_PRICE_MOVE = 0.3;
/** How long a watch entry is kept after its last verdict. */
export const WATCH_KEEP_SEC = 7 * 24 * 3600;
/**
 * Subrequests a watch recompute is assumed to take: a cold `fast` verdict makes about 7 (cache reads, token + info,
 * cache writes), a cached one 1. Recomputes run in rounds of as many as this leaves room for (see `verdictRoom`).
 */
export const WATCH_VERDICT_SUBREQUESTS = 8;

/** Contract v1.2 watch item. */
export interface WatchItem {
  mint: string;
  level: Level | null;
  headline: string | null;
  signalIds: string[];
  depth: "fast";
  asOf: string;
}

/** Last fast verdict of a mint plus the market snapshot (tokens/multi) it was taken against. */
export interface WatchEntry {
  level: Level | null;
  headline: string | null;
  signalIds: string[];
  /** epoch ms of the verdict */
  at: number;
  price: number | null;
  reserve: number | null;
  /** The verdict was partial (a core call failed): recompute at the next check. */
  partial?: boolean;
}

export interface Snapshot {
  price: number | null;
  reserve: number | null;
}

/** 32-bit FNV-1a of `s`, as 8 hex digits. */
export function fnv1a(s: string): string {
  let h = 0x811c9dc5;
  for (let i = 0; i < s.length; i++) {
    h ^= s.charCodeAt(i);
    h = Math.imul(h, 0x01000193);
  }
  return (h >>> 0).toString(16).padStart(8, "0");
}

/**
 * Shards of a watchlist's entries. Each mint belongs to one shard (by its hash), so adding or removing a token only
 * resets the entries of its own shard (about a quarter of the list) instead of the whole list, while a check still
 * makes at most this many reads and writes however long the list.
 */
export const WATCH_SHARDS = 4;

/**
 * Edge-cache keys of a watchlist (the set of mints, in any order), each with the mints whose last entries it holds:
 * one per non-empty shard, named by the shard and the set of mints in it. Entries describe a token, not its watcher,
 * so two lists that share a key only share correct entries.
 */
export function watchSetKeys(mints: string[]): Map<string, string[]> {
  const shards: string[][] = Array.from({ length: WATCH_SHARDS }, () => []);
  for (const m of mints) shards[parseInt(fnv1a(m), 16) % WATCH_SHARDS]!.push(m);
  const keys = new Map<string, string[]>();
  shards.forEach((ms, i) => {
    if (ms.length > 0) keys.set(`watchset:${i}:${fnv1a([...ms].sort().join(","))}`, ms);
  });
  return keys;
}

/**
 * Price and total reserve of every mint from `tokens/multi` (30 per call, ≤ 2 in flight). Mints CoinGecko
 * does not know get an empty snapshot; mints of a failed chunk are absent (not screened).
 */
export async function prescreen(s: Services, mints: string[]): Promise<Map<string, Snapshot>> {
  const chunks: string[][] = [];
  for (let i = 0; i < mints.length; i += MULTI_MAX) chunks.push(mints.slice(i, i + MULTI_MAX));
  const out = new Map<string, Snapshot>();
  await mapLimit(chunks, 2, async (chunk) => {
    const r = await s.cg.tokensMulti(chunk);
    if (!r.ok) {
      console.warn("watch tokens/multi failed", r.status, r.message);
      return;
    }
    for (const m of chunk) out.set(m, { price: null, reserve: null });
    for (const t of r.data.data ?? []) {
      const addr = t.attributes?.address ?? idToAddress(t.id);
      if (addr && out.has(addr)) out.set(addr, { price: num(t.attributes?.price_usd), reserve: num(t.attributes?.total_reserve_in_usd) });
    }
  });
  return out;
}

/** How far `now` moved from `then`, in multiples of `threshold` (0 when below it). */
export function moveScore(then: number | null, now: number | null, threshold: number): number {
  if (then === null && now === null) return 0;
  if (then === null || now === null) return Infinity;
  if (then <= 0) return now > 0 ? Infinity : 0;
  const rel = Math.abs(now - then) / then;
  return rel >= threshold ? rel / threshold : 0;
}

type Reason = { kind: "moved"; score: number } | { kind: "missing" } | { kind: "stale"; at: number };

/** Why `entry` needs a fresh verdict, or null when it still holds. */
export function recheckReason(entry: WatchEntry | null, snap: Snapshot | undefined, now: number): Reason | null {
  if (!entry) return { kind: "missing" };
  if (snap) {
    const score = Math.max(moveScore(entry.reserve, snap.reserve, WATCH_RESERVE_MOVE), moveScore(entry.price, snap.price, WATCH_PRICE_MOVE));
    if (score > 0) return { kind: "moved", score };
  }
  if (entry.partial || now - entry.at >= WATCH_STALE_SEC * 1000) return { kind: "stale", at: entry.at };
  return null;
}

/** Moved first (largest move first), then never checked, then oldest. */
function priority(a: Reason, b: Reason): number {
  const rank = (r: Reason) => (r.kind === "moved" ? 0 : r.kind === "missing" ? 1 : 2);
  if (rank(a) !== rank(b)) return rank(a) - rank(b);
  if (a.kind === "moved" && b.kind === "moved") return b.score - a.score;
  if (a.kind === "stale" && b.kind === "stale") return a.at - b.at;
  return 0;
}

const cmp = (x: string, y: string) => (x < y ? -1 : x > y ? 1 : 0);

/**
 * The item for a mint's last entry. A partial verdict raised only because a call failed ("Some checks could not run
 * right now") says nothing about the token: it is shown without a level, as discover and search show it
 * (`failedOnlyBadge`). The entry itself is kept as it is, so the next check recomputes it (`recheckReason`).
 */
function itemOf(mint: string, e: WatchEntry | null, now: number): WatchItem {
  const failedOnly = e?.partial === true && e.headline === PARTIAL_HEADLINE;
  return {
    mint,
    level: failedOnly ? null : (e?.level ?? null),
    headline: failedOnly ? null : (e?.headline ?? null),
    signalIds: failedOnly ? [] : (e?.signalIds ?? []),
    depth: "fast",
    asOf: isoNow(e ? e.at : now),
  };
}

/**
 * Recomputes the request can still afford: as many WATCH_VERDICT_SUBREQUESTS as fit before Cache API writes stop
 * (limit - WRITE_RESERVE). Unbounded without a request scope (tests, scripts).
 */
function verdictRoom(s: Services): number {
  const sc = s.scope;
  return sc ? Math.max(0, Math.floor((sc.limit - WRITE_RESERVE - sc.used) / WATCH_VERDICT_SUBREQUESTS)) : Infinity;
}

/**
 * Batch re-check of a watchlist (contract v1.2 `POST /v1/watch/check`). One `tokens/multi` call per 30
 * mints, then a `fast` verdict (token + info) only for mints whose reserve moved ≥ 20% or price ≥ 30%
 * since their last verdict, whose verdict is older than 1 h, or that have none; at most 10 per request (moved
 * first, then never checked, then oldest) and only while the request has subrequests left for them (about 5 cold
 * verdicts on the Free plan's 50). The rest return their last known verdict and are picked up by the next check; null
 * only when never computed, or when the last verdict was partial only because a call failed (`itemOf`). The list's
 * entries are read once and written once per shard (`watchSetKeys`, at most WATCH_SHARDS of each); a shard's write is
 * held back (see `holdBack`) before the first verdict that touches it, so what this check computed is always saved
 * for the next one. Never-checked mints go shard by shard, so filling in a new list writes few shards per check.
 */
export async function watchCheck(s: Services, mints: string[]): Promise<WatchItem[]> {
  const now = s.now();
  const keys = watchSetKeys(mints);
  const keyOf = new Map<string, string>();
  for (const [key, ms] of keys) for (const m of ms) keyOf.set(m, key);
  const latest = new Map<string, WatchEntry | null>();
  const changed = new Set<string>();
  const releases: Array<() => void> = [];
  try {
    const [snaps, kept] = await Promise.all([
      prescreen(s, mints),
      Promise.all([...keys.keys()].map(async (key) => [key, await s.cache.get<Record<string, WatchEntry>>(key)] as const)),
    ]);
    const keptBy = new Map(kept);
    for (const m of mints) {
      const e = keptBy.get(keyOf.get(m)!)?.[m];
      latest.set(m, e && now - e.at < WATCH_KEEP_SEC * 1000 ? e : null);
    }

    const due = mints
      .map((mint) => ({ mint, reason: recheckReason(latest.get(mint) ?? null, snaps.get(mint), now) }))
      .filter((d): d is { mint: string; reason: Reason } => d.reason !== null)
      // Never-checked mints shard by shard: a check that fills in a new list touches (and writes) as few shards as it can.
      .sort((a, b) => priority(a.reason, b.reason) || (a.reason.kind === "missing" ? cmp(keyOf.get(a.mint)!, keyOf.get(b.mint)!) : 0))
      .slice(0, WATCH_RECOMPUTE_MAX);

    const recompute = async ({ mint }: { mint: string }) => {
      const snap = snaps.get(mint);
      let entry: WatchEntry;
      try {
        const v = await getCachedVerdict(s, mint, "fast");
        const at = Date.parse(v.asOf);
        entry = {
          level: v.verdict.level,
          headline: v.verdict.headline,
          signalIds: v.signals.filter((x) => x.severity === "danger" || x.severity === "warn").map((x) => x.id),
          at: Number.isFinite(at) ? at : now,
          price: snap?.price ?? null,
          reserve: snap?.reserve ?? null,
          ...(isPartial(v) ? { partial: true } : {}),
        };
      } catch (e) {
        // Not a token CoinGecko knows: remember that, so it is not looked up again until it appears or ages out.
        if (e instanceof ApiError && e.code === "NOT_FOUND") entry = { level: null, headline: null, signalIds: [], at: now, price: snap?.price ?? null, reserve: snap?.reserve ?? null };
        else {
          console.warn("watch verdict failed", mint, (e as Error)?.message ?? String(e));
          return;
        }
      }
      latest.set(mint, entry);
      changed.add(keyOf.get(mint)!);
    };
    // In rounds sized to the subrequests left (cold verdicts: about 5 per request; cached ones cost one read, so more
    // fit). Each round first holds back one write per shard it is the first to touch, kept out of the fetches' reach
    // until the verdicts are in. The mints that do not fit keep their last entry and come first next time.
    const held = new Set<string>();
    let next = 0;
    while (next < due.length) {
      let batch = due.slice(next, next + Math.min(due.length - next, verdictRoom(s)));
      const fresh = new Set(batch.map((d) => keyOf.get(d.mint)!).filter((k) => !held.has(k)));
      if (fresh.size > 0) {
        releases.push(holdBack(s, fresh.size));
        for (const k of fresh) held.add(k);
        batch = batch.slice(0, verdictRoom(s));
      }
      if (batch.length === 0) break;
      await mapLimit(batch, LEVEL_CONCURRENCY, recompute);
      next += batch.length;
    }
  } finally {
    for (const release of releases) release();
  }

  for (const key of changed) {
    const set: Record<string, WatchEntry> = {};
    for (const m of keys.get(key)!) {
      const e = latest.get(m);
      if (e) set[m] = e;
    }
    await s.cache.put(key, set, WATCH_KEEP_SEC);
  }
  return mints.map((m) => itemOf(m, latest.get(m) ?? null, now));
}
