import { MULTI_MAX } from "../coingecko/client";
import { idToAddress, isPool, type PoolListResponse, type PoolResource } from "../coingecko/types";
import { fixed, num } from "../lib/num";
import type { Services } from "../services";
import { FAMOUS } from "../verdict/famous";
import { mainPoolOf, PAYOUT_MINTS, poolView, realReserveUsd, saneTotalUsd } from "../verdict/pools";
import { ESTABLISHED_LISTED, ESTABLISHED_POOL } from "../verdict/signals";
import type { VerdictResponse } from "../verdict/types";
import { addLevels, reserveUnreal, searchGroups, type SearchGroup, type SearchScreen, type TokenListItem } from "./items";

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
 * reserve is unreal (its verdict's finding, or a fake pool in the pre-screen) or its verdict found it using another
 * token's name (a copy is never the token copied), nor, once the answer is graded, when `a` is unlisted and has no
 * verdict: its liquidity is then a pool list's claim that nothing has checked. The relation is strict, so look-alike
 * marks never point at each other.
 */
function moreEstablished(a: SearchGroup, b: SearchGroup, now: number): boolean {
  if (a.unreal || a.borrower) return false;
  if (a.ungraded && !a.listed) return false;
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

/** A search result token as `tokens/multi` describes it, for `searchScreenOf`. */
export interface ScreenedToken {
  mint: string;
  /** CoinGecko-listed (`coingecko_coin_id`). */
  listed: boolean;
  /** CoinGecko's `total_reserve_in_usd`, or null. */
  totalReserveUsd: number | null;
}

/**
 * What the top pools of a search result token (with composition, from `tokens/multi`) say before any verdict, read
 * the way its verdict reads them (`realLiquidityUsd`, `fakeLiquidity` in verdict/signals.ts):
 * - `liquidityUsd`: the main pool's real reserve (`mainPoolOf`), or for an established token its sane total when that
 *   is at least twice the main pool's (it trades across many pools). Without a main pool: CoinGecko's total when no
 *   pool is fake, else the real reserves of its pools together (a copy whose only pool claims $211M against $15 of
 *   SOL: $30).
 * - `fake`: one of its pools has a fake reserve and the token is not established. Not `poolCheckOf`'s "emptied" test,
 *   which compares the matched pool with what the item showed: a search item shows its deepest matched pool, and for
 *   a real token that can be a spam pair claiming many times its real liquidity (see `reserveUnreal`).
 * "Established" is what a pool list can tell of the verdict's rule: a settlement asset (wSOL, USDC, USDT), a listed
 * token whose main pool is a month old, or a main pool six months old holding $1M. The verdict raises no
 * `fake_liquidity` for such a token either: its side of a one-sided stable or concentrated pool is real money.
 */
export function searchScreenOf(t: ScreenedToken, pools: PoolResource[], now: number): SearchScreen {
  const views = pools.map((p) => poolView(p, t.mint));
  const main = mainPoolOf(views);
  const created = main?.createdAt ? Date.parse(main.createdAt) : NaN;
  const ageDays = Number.isFinite(created) ? (now - created) / 86_400_000 : null;
  const established =
    PAYOUT_MINTS.has(t.mint) ||
    (!!main &&
      ageDays !== null &&
      ((t.listed && ageDays >= ESTABLISHED_LISTED.minPoolAgeDays) || (ageDays >= ESTABLISHED_POOL.minAgeDays && main.reserveUsd >= ESTABLISHED_POOL.minReserveUsd)));
  const anyFake = views.some((v) => v.fake);
  let liquidityUsd: number | null;
  if (main) {
    const spread = established && t.totalReserveUsd !== null ? saneTotalUsd(views, t.totalReserveUsd) : null;
    liquidityUsd = spread !== null && spread >= 2 * main.liquidityUsd ? spread : main.liquidityUsd;
  } else if (views.length === 0) liquidityUsd = null;
  else if (!anyFake && t.totalReserveUsd !== null) liquidityUsd = t.totalReserveUsd;
  else liquidityUsd = views.reduce((sum, v) => sum + realReserveUsd(v), 0);
  return { liquidityUsd, fake: anyFake && !established };
}

/**
 * Composition pre-screen of search results, one `tokens/multi?include=top_pools&include_composition=true` call for
 * all of them (pool lists carry no composition), made before any verdict so the request's subrequest budget cannot
 * refuse it: each group CoinGecko answers for gets its `screen`, and `unreal` when one of its pools is fake. Only
 * about ten results get a verdict; without this the others showed the pool list's raw reserve ($211M for a copy whose
 * verdict counts $30) and ranked above graded fakes. When the call fails the groups are returned as they are (the
 * same array). `opts.timeoutMs` limits the call, a retry included (see `CoinGeckoClient.get`).
 */
export async function screenSearch(s: Services, groups: SearchGroup[], opts: { timeoutMs?: number } = {}): Promise<SearchGroup[]> {
  const mints = groups.slice(0, MULTI_MAX).map((g) => g.mint);
  if (mints.length === 0) return groups;
  const screens = new Map<string, SearchScreen>();
  try {
    const r = await s.cg.tokensMulti(mints, opts);
    if (!r.ok) {
      console.warn("search tokens/multi failed", r.status, r.message);
      return groups;
    }
    const pools = new Map<string, PoolResource>();
    for (const inc of r.data.included ?? []) if (isPool(inc)) pools.set(inc.id, inc);
    const listed = new Map(groups.map((g) => [g.mint, g.listed]));
    for (const t of r.data.data ?? []) {
      const mint = t.attributes?.address ?? idToAddress(t.id);
      if (!mint) continue;
      const refs = t.relationships?.top_pools?.data ?? [];
      const token = { mint, listed: !!t.attributes?.coingecko_coin_id || listed.get(mint) === true, totalReserveUsd: num(t.attributes?.total_reserve_in_usd) };
      screens.set(mint, searchScreenOf(token, refs.map((x) => pools.get(x.id)).filter((p): p is PoolResource => !!p), s.now()));
    }
  } catch (e) {
    // The CoinGecko daily budget ran out: the search still answers from the pool list.
    console.warn("search tokens/multi failed", (e as Error)?.message ?? String(e));
    return groups;
  }
  return groups.map((g) => {
    const screen = screens.get(g.mint);
    return screen ? { ...g, screen, ...(screen.fake ? { unreal: true } : {}) } : g;
  });
}

/**
 * Search results once graded: look-alike marks and order from what the verdicts found, not from raw reserves, which
 * fake pools inflate (a copy "POPCAT" claiming $210M outranked the real one and made it look like the copy).
 * - Graded groups are compared by their verdict's liquidity. One whose verdict finds its reserve unreal (a
 *   `fake_liquidity` danger, or its matched pool emptied when that pool is the verdict's main pool: a deep spam pair
 *   of the real token does not count, see `reserveUnreal`) or finds it borrowing another token's name is never the
 *   better-established token. Look-alikes are marked again on that basis (`markLookalikes`), then from the verdict's
 *   name signals (`nameLookalike`); famous tokens themselves are never marked.
 * - Groups without a verdict (past the ones graded, or a verdict that failed or did not fit the request) keep what
 *   the pre-screen found (`screenSearch`): unreal when one of their pools is fake, and compared by the liquidity it
 *   counted. An unlisted one is never the better-established token, with or without a pre-screen (`moreEstablished`):
 *   nothing has checked the reserve its pool claims, so no token is labelled a look-alike of it.
 * - Order: CoinGecko-listed tokens that match the query exactly, are not look-alikes and borrow no name first (the
 *   real token for "bonk", "jup", "render"), then the other graded tokens, then the ungraded ones, then those whose
 *   reserve is unreal; by liquidity within each (the verdict's when graded, else the pre-screen's), then by the
 *   original order. Among those whose reserve is unreal the graded ones come first, so a fake with a DANGER badge is
 *   never below one without a badge, and each kind is ordered by the liquidity its tile shows (as a better-established
 *   token a graded fake counts for nothing, but its verdict still reports what its pool can pay out).
 * `groups[i].item` is item `i` as the pool list gave it (before the pre-screen and its verdict were applied).
 */
export function settleSearch(groups: SearchGroup[], items: SearchItem[], graded: Map<SearchItem, Graded>, q: string, now: number): SearchItem[] {
  const sane = groups.map((g, i): SearchGroup => {
    const x = graded.get(items[i]!);
    if (!x) return { ...g, ungraded: true, totalUsd: g.screen?.liquidityUsd ?? g.totalUsd };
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
    // A graded unreal group's `totalUsd` is 0 (it is nobody's better-established token); its place among the unreal
    // ones goes by what its verdict counts.
    const liq = g.unreal && x ? (num(x.v.market.liquidityUsd) ?? 0) : g.totalUsd;
    return { it, i, tier, ungraded: x ? 0 : 1, liq };
  });
  keyed.sort((a, b) => a.tier - b.tier || (a.tier === 3 ? a.ungraded - b.ungraded : 0) || b.liq - a.liq || a.i - b.i);
  return keyed.map((k) => k.it);
}

/** With a deadline, the pre-screen is one call of at most this long (the client's timeout), a retry included. */
export const SCREEN_TIMEOUT_MS = 4000;
/** How long the token asked for is graded alone before the other results start (see `searchItems`). */
export const HEAD_START_MS = 700;
/** No head start with less than this left of the deadline. */
export const HEAD_START_MIN_LEFT_MS = 3000;
/** With a deadline, the pre-screen is skipped when less than this is left of it, */
export const SCREEN_MIN_MS = 500;
/** and no verdict is started with less than this left: none would be back in time. */
export const GRADE_MIN_MS = 1000;

/** `p`'s value, or null once the wall clock reaches `deadline` (epoch ms); without a deadline, `p`'s value. */
async function within<T>(p: Promise<T>, deadline: number | undefined): Promise<T | null> {
  if (deadline === undefined) return p;
  let timer: ReturnType<typeof setTimeout> | undefined;
  const late = new Promise<null>((resolve) => {
    timer = setTimeout(() => resolve(null), Math.max(0, deadline - Date.now()));
  });
  try {
    return await Promise.race([p, late]);
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Search items with fast verdict levels for the matching ones, look-alike marks and an order that trusts them.
 * Every item's liquidity is what its verdict counts: the verdict's own for the graded ones, the pre-screen's for the
 * rest (the pool list's raw reserve only for a token the pre-screen did not cover). `levels` caps the verdicts
 * (default SEARCH_LEVELS).
 *
 * `deadline` (epoch ms, wall clock) is when the items must be on their way, however slow CoinGecko is: the pre-screen
 * gets at most what is left until then (SCREEN_TIMEOUT_MS at most; skipped with under SCREEN_MIN_MS left), verdicts
 * are started only with GRADE_MIN_MS left, and at the deadline the items go out with the verdicts that are in; one
 * that comes back later is not applied. `complete` is false when a step was left out or cut short that way, or the
 * pre-screen failed: the caller keeps such an answer only briefly, and the next request, which finds the verdicts that
 * did come back cached, finishes it.
 */
export async function searchItems(
  s: Services,
  r: PoolListResponse,
  q: string,
  limit: number,
  opts: { levels?: number; deadline?: number } = {},
): Promise<{ items: SearchItem[]; complete: boolean }> {
  const now = s.now();
  const { deadline } = opts;
  // Wall clock, not `s.now()`: how much of the caller's waiting time is left.
  const left = () => (deadline === undefined ? Infinity : deadline - Date.now());
  const found = searchGroups(r, limit);
  let groups = found;
  if (found.length > 0 && left() >= SCREEN_MIN_MS)
    groups = await screenSearch(s, found, deadline === undefined ? {} : { timeoutMs: Math.min(SCREEN_TIMEOUT_MS, left()) });
  let complete = found.length === 0 || groups !== found;
  // First marks from the pool list and the pre-screen alone: look-alikes are among the items graded.
  const marks = markLookalikes(groups, now);
  const items: SearchItem[] = groups.map((g, i) => ({
    ...g.item,
    liquidityUsd: g.screen && g.screen.liquidityUsd !== null ? fixed(g.screen.liquidityUsd, 0) : g.item.liquidityUsd,
    lookalikeOf: marks[i] ?? null,
  }));
  // Graded in `gradeTargets` order (exact matches and look-alikes first), not list order: when the request runs out of
  // subrequests (a cold search on the Free plan grades about 8 of 10), the ones left without a level are the loosest
  // matches, not the exact-ticker copies of the token searched for (the route then keeps that answer only briefly).
  const targets = gradeTargets(items, q, opts.levels ?? SEARCH_LEVELS).map((i) => items[i]!);
  const graded = new Map<SearchItem, Graded>();
  if (targets.length > 0 && left() < GRADE_MIN_MS) complete = false;
  else {
    let open = true;
    const grade = (list: SearchItem[]) =>
      addLevels(s, list, list.length, undefined, (item, v) => graded.set(item, { v }), { live: () => open });
    // The token asked for goes first: a CoinGecko-listed exact match that is no look-alike gets a head start
    // (HEAD_START_MS, normally enough for its token, info and coin-record calls) before the copies start spending the
    // request's subrequests. Racing them, a cold search on the Free plan could refuse the real token's coin record and
    // leave it, of all results, without a badge.
    const listedMints = new Set(groups.filter((g) => g.listed).map((g) => g.mint));
    const nq = normName(q);
    const head = targets.filter(
      (it) => listedMints.has(it.mint) && !it.lookalikeOf && nq !== "" && (normName(it.symbol) === nq || normName(it.name) === nq),
    );
    const rest = targets.filter((it) => !head.includes(it));
    const grading = (async () => {
      // With little time left (a slow pool search) everything starts at once: a head start would cost the copies
      // their only round.
      const first = head.length > 0 && left() >= HEAD_START_MIN_LEFT_MS ? grade(head) : null;
      // A head start, not a queue: when CoinGecko is slow the copies must not wait out the whole deadline behind it.
      if (first) await Promise.race([first, new Promise((resolve) => setTimeout(resolve, HEAD_START_MS))]);
      else if (head.length > 0) rest.unshift(...head);
      if (open && rest.length > 0) await grade(rest);
      if (first) await first;
    })();
    if ((await within(grading, deadline)) === null) complete = false;
    // From here on the items are as they go out: a verdict still on its way no longer touches them.
    open = false;
    // Not one badge came back (CoinGecko refusing or timing out the token lookups): an answer to keep only briefly.
    if (targets.length > 0 && !targets.some((it) => it.level !== null)) complete = false;
  }
  return { items: settleSearch(groups, items, graded, q, now), complete };
}
