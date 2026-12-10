import type { PoolListResponse } from "../coingecko/types";
import { num } from "../lib/num";
import type { Services } from "../services";
import { FAMOUS } from "../verdict/famous";
import type { VerdictResponse } from "../verdict/types";
import { addLevels, reserveUnreal, searchGroups, type SearchGroup, type TokenListItem } from "./items";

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

/**
 * `a` is better established than `b`: CoinGecko-listed while `b` is not, or ≥10× its liquidity with a track record.
 * Never when `b` is listed and `a` is not (an unlisted copy's fake reserve dwarfs the real token's), nor when `a`'s
 * verdict found its reserve unreal or found it using another token's name (a copy is never the token copied). The
 * relation is strict, so look-alike marks never point at each other.
 */
function moreEstablished(a: SearchGroup, b: SearchGroup, now: number): boolean {
  if (a.unreal || a.borrower) return false;
  if (b.listed && !a.listed) return false;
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

/** A graded search item's fast verdict. */
export interface Graded {
  v: VerdictResponse;
}

/** Mints of the famous tokens copycats borrow names from: never a look-alike themselves. */
const FAMOUS_MINTS = new Set(FAMOUS.map((f) => f.mint));
/** Fast-verdict signals that say a token uses another token's name. */
const NAME_SIGNALS = new Set<string>(["borrowed_name", "impersonation"]);

/** The verdict has a name signal (`borrowed_name` or `impersonation`) at any severity but ok. */
export function borrowsName(v: VerdictResponse): boolean {
  return v.signals.some((sg) => NAME_SIGNALS.has(sg.id) && sg.severity !== "ok");
}

/**
 * `lookalikeOf` from item `i`'s fast verdict: a `borrowed_name` or `impersonation` signal (any severity but ok, so
 * notes count too: "Bonk Level Saviour", "BONK2.0"). The token it names is the famous token with that ticker, or else
 * a CoinGecko-listed token with that ticker in the same results that is better established than item `i` (so its
 * reserve is real and its own verdict does not find it borrowing a name either); shown with its ticker as the results
 * show it. Null when there is no such signal or no such token.
 */
export function nameLookalike(i: number, v: VerdictResponse, items: SearchItem[], groups: SearchGroup[], now: number): SearchItem["lookalikeOf"] {
  for (const sg of v.signals) {
    if (!NAME_SIGNALS.has(sg.id) || sg.severity === "ok" || !sg.value) continue;
    const sym = normName(sg.value);
    const famous = FAMOUS.find((f) => normName(f.symbol) === sym);
    const mint =
      famous?.mint ??
      groups.find((g, j) => j !== i && g.listed && normName(items[j]!.symbol) === sym && moreEstablished(g, groups[i]!, now))?.mint;
    if (!mint || mint === items[i]!.mint) continue;
    return { symbol: items.find((o) => o.mint === mint)?.symbol ?? famous?.symbol ?? sg.value, mint };
  }
  return null;
}

/**
 * Search results once graded: look-alike marks and order from what the verdicts found, not from raw reserves, which
 * fake pools inflate (a copy "POPCAT" claiming $210M outranked the real one and made it look like the copy).
 * - Graded groups are compared by their verdict's liquidity. One whose verdict finds its reserve unreal (a
 *   `fake_liquidity` danger, or its matched pool emptied when that pool is the verdict's main pool: a deep spam pair
 *   of the real token does not count, see `reserveUnreal`) or finds it borrowing another token's name is never the
 *   better-established token. Look-alikes are marked again on that basis (`markLookalikes`), then from the verdict's
 *   name signals (`nameLookalike`); famous tokens themselves are never marked.
 * - Order: CoinGecko-listed tokens that match the query exactly, are not look-alikes and borrow no name first (the
 *   real token for "bonk", "jup", "render"), then the other graded tokens, then the ungraded ones, then those whose
 *   reserve is unreal; by liquidity within each (the verdict's when graded), then by the original order.
 * `groups[i].item` is item `i` as the pool list gave it (before its verdict was applied).
 */
export function settleSearch(groups: SearchGroup[], items: SearchItem[], graded: Map<SearchItem, Graded>, q: string, now: number): SearchItem[] {
  const sane = groups.map((g, i): SearchGroup => {
    const x = graded.get(items[i]!);
    if (!x) return g;
    const unreal = reserveUnreal(g.item, x.v, { mainPoolOnly: true });
    const borrower = !FAMOUS_MINTS.has(g.mint) && borrowsName(x.v);
    return { ...g, totalUsd: unreal ? 0 : (num(x.v.market.liquidityUsd) ?? g.totalUsd), unreal, borrower };
  });
  const marks = markLookalikes(sane, now);
  items.forEach((it, i) => {
    const x = graded.get(it);
    it.lookalikeOf = FAMOUS_MINTS.has(it.mint) ? null : (marks[i] ?? (x ? nameLookalike(i, x.v, items, sane, now) : null));
  });

  const nq = normName(q);
  const tq = q.trim();
  const exact = (it: SearchItem) => it.mint === tq || (!!nq && (normName(it.symbol) === nq || normName(it.name) === nq));
  const keyed = items.map((it, i) => {
    const x = graded.get(it);
    const g = sane[i]!;
    const tier = g.unreal ? 3 : g.listed && !it.lookalikeOf && !g.borrower && exact(it) ? 0 : x ? 1 : 2;
    return { it, i, tier, liq: g.totalUsd };
  });
  keyed.sort((a, b) => a.tier - b.tier || b.liq - a.liq || a.i - b.i);
  return keyed.map((k) => k.it);
}

/** Search items with fast verdict levels for the matching ones, look-alike marks and an order that trusts them. */
export async function searchItems(s: Services, r: PoolListResponse, q: string, limit: number): Promise<SearchItem[]> {
  const now = s.now();
  const groups = searchGroups(r, limit);
  // First marks from the pool list alone: look-alikes are among the items graded.
  const marks = markLookalikes(groups, now);
  const items: SearchItem[] = groups.map((g, i) => ({ ...g.item, lookalikeOf: marks[i] ?? null }));
  // Graded in `gradeTargets` order (exact matches and look-alikes first), not list order: when the request runs out of
  // subrequests (a cold search on the Free plan grades about 8 of 10), the ones left without a level are the loosest
  // matches, not the exact-ticker copies of the token searched for (the route then keeps that answer only briefly).
  const targets = gradeTargets(items, q).map((i) => items[i]!);
  const graded = new Map<SearchItem, Graded>();
  await addLevels(s, targets, targets.length, undefined, (item, v) => graded.set(item, { v }));
  return settleSearch(groups, items, graded, q, now);
}
