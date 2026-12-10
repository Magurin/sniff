import type { PoolListResponse } from "../coingecko/types";
import type { Services } from "../services";
import { addLevels, searchGroups, type SearchGroup, type TokenListItem } from "./items";

/** Contract v1.2 search item. */
export interface SearchItem extends TokenListItem {
  lookalikeOf: { symbol: string; mint: string } | null;
}

/** Items graded per search (fast verdicts). */
export const SEARCH_LEVELS = 10;
/** With fewer matching items than this, the top results are graded too. */
export const SEARCH_MIN_LEVELS = 5;
/** A token with this many times the other's liquidity is the better-established one. */
export const LOOKALIKE_LIQ_RATIO = 10;
/** Liquidity alone establishes a token only once its oldest pool has traded this long. */
export const LOOKALIKE_MIN_AGE_MS = 24 * 3600 * 1000;

/** Case-, space- and punctuation-insensitive form of a ticker or name: "$WIF" = "wif", "Dog wif hat" = "dogwifhat". */
export function normName(s: string | null | undefined): string {
  return (s ?? "").normalize("NFKC").toLowerCase().replace(/[\p{P}\p{S}\s]/gu, "");
}

function namesOf(i: TokenListItem): Set<string> {
  return new Set([normName(i.symbol), normName(i.name)].filter((n) => n.length > 0));
}

/** `a` is better established than `b`: CoinGecko-listed while `b` is not, or ≥10× its liquidity with a track record. */
function moreEstablished(a: SearchGroup, b: SearchGroup, now: number): boolean {
  if (a.listed && !b.listed) return true;
  const seasoned = a.oldestPoolAt !== null && now - a.oldestPoolAt >= LOOKALIKE_MIN_AGE_MS;
  return seasoned && a.totalUsd > 0 && a.totalUsd >= LOOKALIKE_LIQ_RATIO * b.totalUsd;
}

/**
 * `lookalikeOf` for each group: the most established other token in the same results that shares its
 * ticker or name (listed first, then deepest).
 */
export function markLookalikes(groups: SearchGroup[], now: number): Array<SearchItem["lookalikeOf"]> {
  const names = groups.map((g) => namesOf(g.item));
  return groups.map((g, i) => {
    let best: SearchGroup | null = null;
    groups.forEach((o, j) => {
      if (j === i || o.mint === g.mint) return;
      if (![...names[i]!].some((n) => names[j]!.has(n))) return;
      if (!moreEstablished(o, g, now)) return;
      if (!best || (o.listed && !best.listed) || (o.listed === best.listed && o.totalUsd > best.totalUsd)) best = o;
    });
    const b = best as SearchGroup | null;
    return b ? { symbol: b.item.symbol, mint: b.mint } : null;
  });
}

/**
 * Which items to grade, by index: those matching the query (exact ticker/name, the address, or a
 * look-alike first, then a whole-word match, then a substring), in list order within a tier, ≤ `cap`.
 * With fewer than SEARCH_MIN_LEVELS matches the top results fill up the rest.
 */
export function gradeTargets(items: SearchItem[], q: string, cap = SEARCH_LEVELS): number[] {
  const nq = normName(q);
  const lq = q.trim().toLowerCase();
  const word = new RegExp(`(^|[^\\p{L}\\p{N}])${lq.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}($|[^\\p{L}\\p{N}])`, "u");
  const tier = (i: SearchItem): number | null => {
    if (i.mint === q.trim() || i.poolAddress === q.trim() || i.lookalikeOf) return 0;
    if (nq && (normName(i.symbol) === nq || normName(i.name) === nq)) return 0;
    const sym = i.symbol.toLowerCase();
    const name = i.name.toLowerCase();
    if (word.test(sym) || word.test(name)) return 1;
    if ((nq && (normName(i.symbol).includes(nq) || normName(i.name).includes(nq))) || sym.includes(lq) || name.includes(lq)) return 2;
    return null;
  };
  const ranked = items
    .map((it, idx) => ({ idx, t: tier(it) }))
    .filter((x): x is { idx: number; t: number } => x.t !== null)
    .sort((a, b) => a.t - b.t || a.idx - b.idx)
    .slice(0, cap)
    .map((x) => x.idx);
  for (let idx = 0; ranked.length < Math.min(SEARCH_MIN_LEVELS, cap) && idx < items.length; idx++) if (!ranked.includes(idx)) ranked.push(idx);
  return ranked;
}

/** Search items with look-alike marks and fast verdict levels for the matching ones. */
export async function searchItems(s: Services, r: PoolListResponse, q: string, limit: number): Promise<SearchItem[]> {
  const groups = searchGroups(r, limit);
  const marks = markLookalikes(groups, s.now());
  const items: SearchItem[] = groups.map((g, i) => ({ ...g.item, lookalikeOf: marks[i] ?? null }));
  const graded = new Set(gradeTargets(items, q).map((i) => items[i]!));
  await addLevels(s, items, graded.size, (item) => graded.has(item));
  return items;
}
