// Verdict rules for the settlement assets (wrapped SOL, USDC, USDT), for a coin record that could not be read, and
// for `fastLevel` on partial verdicts, on synthetic facts (no recording holds wSOL or USDT).
import { describe, expect, it } from "vitest";
import type { PoolAttributes } from "../src/coingecko/types";
import { buildVerdict, COIN_MISSING_CAP, computeSignals, PARTIAL_HEADLINE } from "../src/verdict/engine";
import { mainPoolOf, PAYOUT_MINTS, poolView, type PoolView } from "../src/verdict/pools";
import { resolveLookalike } from "../src/verdict/service";
import * as S from "../src/verdict/signals";
import type { Facts, InfoAttrs, Lookalike } from "../src/verdict/signals";
import type { Services } from "../src/services";
import { NOW } from "./helpers";

const WSOL = "So11111111111111111111111111111111111111112";
const USDC = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v";
const USDT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB";
const OTHER = "Sniff1111111111111111111111111111111111111";
const DAY = 86_400_000;

function pool(base: string, quote: string, judged: string, attrs: Partial<PoolAttributes>, dex = "orca"): PoolView {
  return poolView(
    {
      attributes: { address: "PooL111111111111111111111111111111111111111", name: "A / B", ...attrs },
      relationships: { base_token: { data: { id: `solana_${base}` } }, quote_token: { data: { id: `solana_${quote}` } }, dex: { data: { id: dex } } },
    },
    judged,
  );
}

function facts(mint: string, pools: PoolView[], info: Partial<InfoAttrs>, over: Partial<Facts> = {}): Facts {
  return {
    mint,
    now: NOW,
    token: { address: mint, name: "Token", symbol: "TKN", decimals: 9, price_usd: "150", fdv_usd: "10000000000", total_reserve_in_usd: "800000000", volume_usd: { h24: "900000000" } },
    info: { address: mint, gt_score: 90, gt_verified: true, coingecko_coin_id: null, mint_authority: "no", freeze_authority: "no", is_honeypot: "no", holders: { count: 1000, distribution_percentage: { top_10: "20", "11_20": "10", "21_40": "10", rest: "60" } }, ...info } as InfoAttrs,
    pools,
    mainPool: mainPoolOf(pools),
    poolDetail: null,
    topHolders: null,
    holdersChart: null,
    topTraders: null,
    trades: null,
    liquidityEvents: null,
    coin: null,
    ...over,
  };
}

const verdictOf = (f: Facts, depth: "fast" | "full", partial = false) => {
  const fast = buildVerdict({ facts: f, depth: "fast", resolvedFrom: "token", asOf: "2026-12-08T20:45:00Z", partial });
  if (depth === "fast") return fast;
  return buildVerdict({ facts: f, depth: "full", resolvedFrom: "token", asOf: "2026-12-08T20:45:00Z", partial, fast: { level: fast.verdict.level, headline: fast.verdict.headline } });
};

describe("settlement assets are established", () => {
  // Like live wSOL: the pools listed for it are other tokens' pools with a made-up reserve (none can be its main
  // pool), CoinGecko gives no rank, and the 10 largest holders (pool vaults, exchanges) hold 60% of it.
  const lopsided = (judged: string) =>
    pool("Meme11111111111111111111111111111111111111", judged, judged, { reserve_in_usd: "5000000000", base_token_liquidity_usd: "5000000000", quote_token_liquidity_usd: "10", pool_created_at: new Date(NOW - 2 * DAY).toISOString() });
  const SOLANA: Lookalike = { id: "solana", name: "Solana", symbol: "sol", rank: 5, sameTwitter: false };
  const wsolLike = (mint: string) =>
    facts(
      mint,
      [lopsided(mint)],
      { name: "Wrapped SOL", symbol: "SOL", coingecko_coin_id: "wrapped-solana", holders: { count: 3_000_000, distribution_percentage: { top_10: "60", "11_20": "15", "21_40": "15", rest: "10" } } },
      { token: { address: mint, name: "Wrapped SOL", symbol: "SOL", decimals: 9, price_usd: "150", fdv_usd: "10000000000", total_reserve_in_usd: "800000000" }, lookalike: SOLANA },
    );

  it("wSOL without a main pool or a rank, top 10 at 60%: NO_RED_FLAGS and no look-alike warning, fast and full", () => {
    const f = wsolLike(WSOL);
    expect(f.mainPool).toBeNull();
    expect(f.coin?.rank ?? null).toBeNull();
    expect(S.isEstablished(f)).toBe(true);
    for (const depth of ["fast", "full"] as const) {
      const v = verdictOf(f, depth);
      expect(v.verdict.level, depth).toBe("NO_RED_FLAGS");
      expect(v.verdict.headline, depth).toMatch(/^No red flags in \d+ checks$/);
      expect(v.signals.filter((s) => s.severity === "danger" || s.severity === "warn"), depth).toEqual([]);
      expect(v.signals.find((s) => s.id === "top10_share"), depth).toMatchObject({ severity: "info", value: "60%", why: expect.stringMatching(/exchanges, treasuries/) });
      expect(v.signals.find((s) => s.id === "impersonation"), depth).toBeUndefined();
    }
    expect(verdictOf(f, "full").signals.find((s) => s.id === "top40_share")).toMatchObject({ severity: "info", value: "90%" });
  });

  it("the look-alike check is not made for them (no CoinGecko call)", async () => {
    // An established token returns before the services are touched: an empty object would throw otherwise.
    const none = {} as Services;
    for (const mint of PAYOUT_MINTS) expect(await resolveLookalike(none, wsolLike(mint), false), mint).toBeUndefined();
    await expect(resolveLookalike(none, wsolLike(OTHER), false)).rejects.toThrow();
  });

  it("the same facts on any other mint keep their grades: DANGER on the holder share, look-alike of Solana", () => {
    const f = wsolLike(OTHER);
    expect(S.isEstablished(f)).toBe(false);
    for (const depth of ["fast", "full"] as const) {
      const v = verdictOf(f, depth);
      expect(v.verdict).toMatchObject({ level: "DANGER", headline: "Top 10 wallets hold 60% of supply" });
      expect(v.signals.find((s) => s.id === "impersonation"), depth).toMatchObject({ severity: "warn", title: "Look-alike of a known coin" });
    }
  });

  it("wrapped SOL, USDC and USDT, and only they", () => {
    expect([...PAYOUT_MINTS].sort()).toEqual([USDC, USDT, WSOL].sort());
    for (const mint of PAYOUT_MINTS) expect(S.isEstablished(facts(mint, [], { gt_verified: false })), mint).toBe(true);
    expect(S.isEstablished(facts(OTHER, [], { gt_verified: false }))).toBe(false);
  });
});

describe("coin record unavailable (Facts.coinMissing)", () => {
  const WHY = "Could not confirm right now whether this is an issuer-backed token (stablecoin, wrapped or staked asset); check again in a moment.";
  const authorities = { mint_authority: "yes", freeze_authority: "yes" };
  // A deep two-year-old pool against SOL: established by its pool, as USDT is.
  const deep = (mint: string) =>
    pool(mint, WSOL, mint, {
      reserve_in_usd: "20000000",
      base_token_liquidity_usd: "10000000",
      quote_token_liquidity_usd: "10000000",
      pool_created_at: new Date(NOW - 730 * DAY).toISOString(),
      transactions: { h1: { buys: 400, sells: 410 }, h24: { buys: 9000, sells: 9100, buyers: 3000, sellers: 3100 } },
    });
  const sevs = (f: Facts) => Object.fromEntries(computeSignals(f, "fast").filter((s) => s.id === "mint_authority" || s.id === "freeze_authority").map((s) => [s.id, s.severity]));

  it("verified and listed: mint and freeze authority are notes with the 'could not confirm' why; the partial verdict shows no signal headline", () => {
    for (const mint of [USDT, OTHER]) {
      const f = facts(mint, [deep(mint)], { ...authorities, coingecko_coin_id: "tether" }, { coinMissing: true });
      const out = computeSignals(f, "fast");
      expect(out.find((s) => s.id === "mint_authority"), mint).toMatchObject({ severity: "info", title: "Mint authority active", why: WHY });
      expect(out.find((s) => s.id === "freeze_authority"), mint).toMatchObject({ severity: "info", title: "Freeze authority active", why: WHY });
      // A missing coin record always comes with a partial verdict (see `computeVerdicts`).
      const v = verdictOf(f, "fast", true);
      expect(v.verdict, mint).toMatchObject({ level: "CAUTION", headline: PARTIAL_HEADLINE, partial: true });
      expect(v.cacheTtlSec).toBe(10);
    }
    expect(Object.keys(COIN_MISSING_CAP).sort()).toEqual(["freeze_authority", "mint_authority"]);
  });

  it("with the record read, the usual rules apply: issuer-backed notes, or the project rule's warning", () => {
    const stable = { id: "tether", symbol: "usdt", name: "Tether", rank: 3, categories: ["Stablecoins"], twitter: null, solanaMint: USDT };
    const issuer = computeSignals(facts(USDT, [deep(USDT)], { ...authorities, coingecko_coin_id: "tether" }, { coin: stable }), "fast");
    expect(issuer.find((s) => s.id === "mint_authority")).toMatchObject({ severity: "info", why: expect.stringMatching(/Issuer-backed tokens/) });
    // The record says it is not issuer-backed (or there is none): an established project's mint authority is a warning.
    const project = facts(OTHER, [deep(OTHER)], { ...authorities, coingecko_coin_id: "x" }, { coin: { ...stable, categories: ["Meme"] } });
    expect(sevs(project)).toEqual({ mint_authority: "warn", freeze_authority: "warn" });
    expect(sevs({ ...project, coin: null, coinMissing: false })).toEqual({ mint_authority: "warn", freeze_authority: "warn" });
    // An issuer-backed token keeps the issuer's why even if the flag were set.
    const both = computeSignals({ ...facts(USDT, [deep(USDT)], { ...authorities, coingecko_coin_id: "tether" }, { coin: stable }), coinMissing: true }, "fast");
    expect(both.find((s) => s.id === "mint_authority")!.why).toMatch(/Issuer-backed tokens/);
  });

  it("not verified, or not listed on CoinGecko: a missing record excuses nothing", () => {
    const unverified = facts(OTHER, [deep(OTHER)], { ...authorities, gt_verified: false, coingecko_coin_id: "tether" }, { coinMissing: true });
    expect(sevs(unverified)).toEqual({ mint_authority: "danger", freeze_authority: "warn" });
    expect(verdictOf(unverified, "fast", true).verdict).toMatchObject({ level: "DANGER", headline: "Mint authority is still active", partial: true });
    const unlisted = facts(OTHER, [deep(OTHER)], { ...authorities, gt_verified: true, coingecko_coin_id: null }, { coinMissing: true });
    expect(sevs(unlisted)).toEqual({ mint_authority: "danger", freeze_authority: "warn" });
    // Other red flags of a verified, listed token are not touched by the missing record.
    const honeypot = facts(OTHER, [deep(OTHER)], { ...authorities, coingecko_coin_id: "x", is_honeypot: "yes" }, { coinMissing: true });
    expect(verdictOf(honeypot, "fast", true).verdict).toMatchObject({ level: "DANGER", headline: "Flagged as a honeypot: selling may be blocked" });
  });

  it("verified and listed but not established (a pool days old): a missing record does not hide a live mint authority", () => {
    const young = pool(OTHER, WSOL, OTHER, {
      reserve_in_usd: "400000",
      base_token_liquidity_usd: "200000",
      quote_token_liquidity_usd: "200000",
      pool_created_at: new Date(NOW - 3 * DAY).toISOString(),
    });
    const f = facts(OTHER, [young], { ...authorities, coingecko_coin_id: "x" }, { coinMissing: true });
    expect(S.isEstablished(f)).toBe(false);
    expect(sevs(f).mint_authority).toBe("danger");
    expect(verdictOf(f, "fast", true).verdict).toMatchObject({ level: "DANGER", headline: "Mint authority is still active", partial: true });
  });
});

describe("fastLevel on a partial full verdict", () => {
  const clean = (mint = OTHER) =>
    facts(mint, [pool(mint, WSOL, mint, { reserve_in_usd: "400000", base_token_liquidity_usd: "200000", quote_token_liquidity_usd: "200000", pool_created_at: new Date(NOW - 60 * DAY).toISOString() })], {}, {
      token: { address: mint, name: "Token", symbol: "TKN", decimals: 6, price_usd: "1", fdv_usd: "2000000", total_reserve_in_usd: "400000" },
    });
  const build = (f: Facts, partial: boolean, fastLevel: "NO_RED_FLAGS" | "CAUTION" = "NO_RED_FLAGS") =>
    buildVerdict({ facts: f, depth: "full", resolvedFrom: "token", asOf: "x", partial, fast: { level: fastLevel, headline: fastLevel === "CAUTION" ? PARTIAL_HEADLINE : "No red flags in 9 checks" } }).verdict;

  it("raised from NO_RED_FLAGS only because it is partial: no fastLevel field at all", () => {
    const v = build(clean(), true);
    expect(v).toMatchObject({ level: "CAUTION", headline: PARTIAL_HEADLINE, partial: true });
    expect("fastLevel" in v).toBe(false);
    expect(JSON.stringify(v)).not.toContain("fastLevel");
  });

  it("complete, or at a level its own signals or its fast verdict give: fastLevel as before", () => {
    expect(build(clean(), false)).toMatchObject({ level: "NO_RED_FLAGS", fastLevel: "NO_RED_FLAGS", partial: false });
    // The fast verdict was partial too (a core call failed): both read CAUTION, nothing "found more".
    expect(build(clean(), true, "CAUTION")).toMatchObject({ level: "CAUTION", fastLevel: "CAUTION", headline: PARTIAL_HEADLINE });
    // Its own signals (two warnings) make it CAUTION: the fast level is reported, partial or not.
    const flagged = clean();
    flagged.info = { ...flagged.info!, freeze_authority: "yes", developer_holding_percentage: "15" };
    for (const partial of [false, true]) {
      const v = build(flagged, partial);
      expect(v).toMatchObject({ level: "CAUTION", fastLevel: "NO_RED_FLAGS", partial });
      expect(v.headline).not.toBe(PARTIAL_HEADLINE);
    }
    // Fast verdicts never carry it.
    expect("fastLevel" in buildVerdict({ facts: clean(), depth: "fast", resolvedFrom: "token", asOf: "x", partial: true }).verdict).toBe(false);
  });
});
