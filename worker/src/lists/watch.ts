import { MULTI_MAX } from "../coingecko/client";
import { idToAddress } from "../coingecko/types";
import { ApiError } from "../lib/errors";
import { isoNow, num } from "../lib/num";
import type { Services } from "../services";
import { getCachedVerdict } from "../verdict/service";
import type { Level } from "../verdict/types";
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

export const watchKey = (mint: string) => `watch:${mint}`;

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

function itemOf(mint: string, e: WatchEntry | null, now: number): WatchItem {
  return {
    mint,
    level: e?.level ?? null,
    headline: e?.headline ?? null,
    signalIds: e?.signalIds ?? [],
    depth: "fast",
    asOf: isoNow(e ? e.at : now),
  };
}

/**
 * Batch re-check of a watchlist (contract v1.2 `POST /v1/watch/check`). One `tokens/multi` call per 30
 * mints, then a `fast` verdict (token + info) only for mints whose reserve moved ≥ 20% or price ≥ 30%
 * since their last verdict, whose verdict is older than 1 h, or that have none; at most 10 per request (moved
 * first, then never checked, then oldest). The rest return their last known verdict; null only when never computed.
 */
export async function watchCheck(s: Services, mints: string[]): Promise<WatchItem[]> {
  const now = s.now();
  const [snaps, entries] = await Promise.all([prescreen(s, mints), Promise.all(mints.map((m) => s.cache.get<WatchEntry>(watchKey(m))))]);
  const latest = new Map<string, WatchEntry | null>(mints.map((m, i) => [m, entries[i] ?? null]));

  const due = mints
    .map((mint) => ({ mint, reason: recheckReason(latest.get(mint) ?? null, snaps.get(mint), now) }))
    .filter((d): d is { mint: string; reason: Reason } => d.reason !== null)
    .sort((a, b) => priority(a.reason, b.reason))
    .slice(0, WATCH_RECOMPUTE_MAX);

  await mapLimit(due, LEVEL_CONCURRENCY, async ({ mint }) => {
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
    await s.cache.put(watchKey(mint), entry, WATCH_KEEP_SEC);
  });

  return mints.map((m) => itemOf(m, latest.get(m) ?? null, now));
}
