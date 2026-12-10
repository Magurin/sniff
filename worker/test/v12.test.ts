// Contract v1.2 verdict rules, on CoinGecko responses recorded on 2026-12-10 (test/fixtures/cg/v12, cg/coins)
// plus the v1.1 list fixtures (cg/lists/tokens) for FUNNY, SKR, LIANG and RUMORS.
import { describe, expect, it } from "vitest";
import type { PoolAttributes } from "../src/coingecko/types";
import { buildVerdict, computeSignals, maxLevel, PARTIAL_HEADLINE } from "../src/verdict/engine";
import { mainPoolOf, poolView, type PoolView } from "../src/verdict/pools";
import * as S from "../src/verdict/signals";
import type { Facts, InfoAttrs } from "../src/verdict/signals";
import type { Level } from "../src/verdict/types";
import { verdictErrors } from "./contract";
import { fixture, harness, LISTS_NOW, MINTS, V12_NOW } from "./helpers";

const V12 = {
  strn: "BbDNAy6X1B9XpSaSt6NG5HiUvbaKjkWEZLPRn5ZdcgXG",
  msol: "mSoLzYCxHdYgdzU16g5QSh3i5K3z3KZK7ytfqcJm7So",
  jose: "13wdWvv6xqCXpSC8enqZLZ66ruHpGWoMVYEcciVLGDhc",
  monero_few: "AXyGp7yPYbgrngARnKTp9rapzxLJgDRMbKrfo1wXkGJE",
  etchy: "BUUTNWtpQP5R7B45eeURCVqpzGyKd3i1efTYiDz2VuRV",
  ubf: "RZJskm7pApxMveHm7wZeUCcPv8a2UzPqQx52t6Npump",
  monero_fake: "H9SRWUjAP9ig638yCWmYXD93HicWsJMzcdrtVvWuz7Zw",
  stellar: "78kK7ei8ZEcofUAv7Ruozh2CECbLVhD13Fz9wuzqjXLM",
  hype: "5tgEgAD3PDvBAd7EXtg2sPbGiwRdwhL3J7TnZDnCeTsC",
  starknet: "3TGn9f96ebkZ4URBSt3gZX5X6wLn1ARZarE4qsZYRiDH",
} as const;
const LISTED = {
  funny: "GVzhPxhxLNBvV7jQJBBa5RvzGexxm6PxcE2NGohLpump",
  skr: "SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3",
  liang: "h649hRTwuLGWh68BzEq8EZqburVdLoiX8ckRcV3pump",
  rumors: "CV8u678L71xAv21rGRjnaxvXkHsXvsb99w8z1NCNpump",
} as const;

async function verdict(mint: string, depth: "fast" | "full", now = V12_NOW, h = harness()) {
  h.clock.now = now;
  const r = await h.get(`/v1/token/${mint}/verdict?depth=${depth}`);
  expect(r.status).toBe(200);
  const body = (await r.json()) as any;
  expect(verdictErrors(body)).toEqual([]);
  return body;
}

const sig = (v: any, id: string) => v.signals.find((s: any) => s.id === id);
const sev = (v: any, id: string) => sig(v, id)?.severity;

describe("v1.2 fast and full agree", () => {
  it("STRN (stale LP label 49%, live pool share 23%): DANGER at both depths, top 10 graded on live composition", async () => {
    for (const depth of ["fast", "full"] as const) {
      const v = await verdict(V12.strn, depth);
      expect(v.verdict.level, depth).toBe("DANGER");
      // 75.8% top 10 - 23.4% in the PumpSwap pool = 52.4% > 50%
      expect(sig(v, "top10_share")).toMatchObject({ severity: "danger", value: "52%" });
      expect(sev(v, "few_sellers")).toBe("danger");
    }
    const full = await verdict(V12.strn, "full");
    expect(full.verdict.fastLevel).toBe("DANGER");
    // v1.4: the stale top_holders "LP 49.3%" label is left out only up to the pool's live 23.4%, so the full figure
    // is the fast one; top_holders_labeled would only repeat it and is not emitted.
    expect(sev(full, "top_holders_labeled")).toBeUndefined();
    expect(sev(full, "lp_unlocked")).toBe("warn");
  });

  it("full responses carry fastLevel, never below it; fast cache is refreshed from the same facts", async () => {
    const h = harness();
    const full = await verdict(LISTED.funny, "full", LISTS_NOW, h);
    expect(full.verdict.fastLevel).toBe("NO_RED_FLAGS");
    expect(full.verdict.level).toBe("CAUTION"); // the full check found more (top 40 wallets)
    const calls = h.cg.calls.length;
    const fast = await verdict(LISTED.funny, "fast", LISTS_NOW, h);
    expect(h.cg.calls.length).toBe(calls); // served from the cache the full check wrote
    expect(fast.verdict.level).toBe(full.verdict.fastLevel);
    expect(fast.asOf).toBe(full.asOf);
    expect(fast.verdict.fastLevel).toBeUndefined();
  });

  it("a full check right after a fast one reuses the token and info snapshot", async () => {
    const h = harness();
    await verdict(V12.strn, "fast", V12_NOW, h);
    h.clock.now += 30_000;
    await harnessGet(h, V12.strn, "full");
    const tokenCalls = h.cg.calls.filter((u) => /\/tokens\/[^/]+\?/.test(u)).length;
    const infoCalls = h.cg.calls.filter((u) => /\/tokens\/[^/]+\/info$/.test(u)).length;
    expect([tokenCalls, infoCalls]).toEqual([1, 1]);
  });

  it("sell_pressure has the same grade at both depths", async () => {
    for (const mint of [V12.strn, V12.msol, MINTS.jup]) {
      const now = mint === MINTS.jup ? undefined : V12_NOW;
      const fast = await verdict(mint, "fast", now ?? Date.parse("2026-12-08T20:45:00Z"));
      const full = await verdict(mint, "full", now ?? Date.parse("2026-12-08T20:45:00Z"));
      expect(sev(full, "sell_pressure"), mint).toBe(sev(fast, "sell_pressure"));
    }
  });
});

async function harnessGet(h: ReturnType<typeof harness>, mint: string, depth: string) {
  const r = await h.get(`/v1/token/${mint}/verdict?depth=${depth}`);
  return (await r.json()) as any;
}

describe("v1.2 new fast signals on recorded tokens", () => {
  it.each([
    ["STRN", V12.strn, "1,957 buyers but only 38 sellers in 24h"],
    // JOSE's PumpSwap pool was emptied ($0 on both sides): nothing to sell into says more than who sold (v1.4).
    ["JOSE", V12.jose, "No liquidity left to sell into"],
    ["MONERO (AXyG)", V12.monero_few, null],
    ["ETCHY", V12.etchy, null],
  ])("few_sellers flags %s", async (_n, mint, headline) => {
    const v = await verdict(mint, "fast");
    expect(sev(v, "few_sellers")).toBe("danger");
    expect(v.verdict.level).toBe("DANGER");
    if (headline) expect(v.verdict.headline).toBe(headline);
  });

  it("few_sellers flags none of the 20 trending pools recorded with the fixtures", () => {
    const r = fixture("v12", "trending_pools");
    expect(r.data).toHaveLength(20);
    for (const p of r.data) {
      const mint = p.relationships.base_token.data.id.replace(/^solana_/, "");
      const view = poolView(p, mint);
      const f = facts({ pools: [view], mainPool: view });
      const s = S.fewSellers(f);
      expect(s?.severity ?? "ok", p.attributes.name).toBe("ok");
    }
  });

  it.each([
    ["UBF", V12.ubf, V12_NOW, "Price down 97% in 6 hours"],
    ["RUMORS", LISTED.rumors, LISTS_NOW, "Price down 90% in 24 hours"],
  ])("price_crash makes %s DANGER", async (_n, mint, now, headline) => {
    for (const depth of ["fast", "full"] as const) {
      const v = await verdict(mint, depth, now);
      expect(v.verdict.level).toBe("DANGER");
      expect(sev(v, "price_crash")).toBe("danger");
      expect(v.verdict.headline).toBe(headline);
    }
  });

  it("price_crash: -50% warns, -80% is danger, never for established tokens, never on a quote-side pool", () => {
    const crash = (h24: string, h6 = "0", info: Partial<InfoAttrs> = {}) =>
      S.priceCrash(facts({ info, pool: { price_change_percentage: { h6, h24 } as any } }))?.severity ?? null;
    expect(crash("-49")).toBeNull();
    expect(crash("-50")).toBe("warn");
    expect(crash("-10", "-81")).toBe("danger");
    expect(crash("-95", "0", { coingecko_coin_id: "x", gt_verified: true })).toBeNull();
  });

  it("price_crash reads the last hour too: a crash right after a pump (PQC: -76% in the hour, +63% on the day)", () => {
    const listed = { coingecko_coin_id: "x", gt_verified: true };
    const crash = (pc: { h1?: string; h6?: string; h24?: string }, info: Partial<InfoAttrs> = {}) => S.priceCrash(facts({ info, pool: { price_change_percentage: pc as any } }));
    expect(crash({ h1: "-75.71", h6: "12.4", h24: "63.35" })).toMatchObject({
      severity: "warn",
      title: "Price falling hard",
      value: "-76%",
      detail: "The price fell 76% in 1 hour.",
      // The warning's headline quotes the value as it is, so a client can tell which signal it is about.
      headline: "Price -76% in 1 hour",
    });
    expect(crash({ h1: "-85", h6: "-20", h24: "40" })).toMatchObject({ severity: "danger", title: "Price crashed", value: "-85%", detail: "The price fell 85% in 1 hour.", headline: "Price down 85% in 1 hour" });
    // Same lines as the longer windows: -50 warns, -80 is danger.
    expect(crash({ h1: "-49.9", h6: "0", h24: "63" })).toBeNull();
    expect(crash({ h1: "-50" })?.severity).toBe("warn");
    expect(crash({ h1: "-79.9" })?.severity).toBe("warn");
    expect(crash({ h1: "-80" })?.severity).toBe("danger");
    // Never for established tokens.
    expect(crash({ h1: "-85", h6: "-85", h24: "-85" }, listed)).toBeNull();
    // The worst window is the one named.
    expect(crash({ h1: "-60", h6: "-70", h24: "-65" })!.headline).toBe("Price -70% in 6 hours");
    expect(crash({ h1: "-60", h6: "-70", h24: "-90" })!.headline).toBe("Price down 90% in 24 hours");
    // Windows that tie name the shortest one: a pool minutes old reports the same change in all three.
    expect(crash({ h1: "-76", h6: "-76", h24: "10" })!.headline).toBe("Price -76% in 1 hour");
    expect(crash({ h1: "-88", h6: "-88", h24: "-88" })).toMatchObject({ severity: "danger", detail: "The price fell 88% in 1 hour.", headline: "Price down 88% in 1 hour" });
    expect(crash({ h1: "-10", h6: "-90", h24: "-90" })!.headline).toBe("Price down 90% in 6 hours");
    // On a pool that quotes other tokens in this one the change is the other token's.
    const quoteSide = poolView(
      { attributes: { address: "q", reserve_in_usd: "200000", price_change_percentage: { h1: "-90" } as any }, relationships: { base_token: { data: { id: "solana_Other" } }, quote_token: { data: { id: `solana_${MINT}` } }, dex: { data: { id: "orca" } } } },
      MINT,
    );
    expect(S.priceCrash(facts({ mainPool: quoteSide, pools: [quoteSide] }))).toBeNull();
  });

  it("a warn price_crash speaks before a warn few_sellers; a danger few_sellers still wins", () => {
    const pool = (sellers: number): Partial<PoolAttributes> => ({
      price_change_percentage: { h1: "-76", h6: "5", h24: "63" } as any,
      transactions: { h1: { buys: 50, sells: 50 }, h24: { buys: 3000, sells: 900, buyers: 1000, sellers } },
    });
    const verdictOf = (f: Facts) => buildVerdict({ facts: f, depth: "fast", resolvedFrom: "token", asOf: "x" }).verdict;
    const warned = facts({ pool: pool(260) });
    const signals = computeSignals(warned, "fast");
    expect(signals.find((s) => s.id === "price_crash")).toMatchObject({ severity: "warn", headlineBefore: "few_sellers" });
    expect(signals.find((s) => s.id === "few_sellers")).toMatchObject({ severity: "warn", headline: "260 sellers for 1,000 buyers in 24h" });
    expect(verdictOf(warned)).toMatchObject({ level: "CAUTION", headline: "Price -76% in 1 hour" });
    // Almost nobody selling is a danger and heads the verdict, as before.
    expect(verdictOf(facts({ pool: pool(100) }))).toMatchObject({ level: "DANGER", headline: "1,000 buyers but only 100 sellers in 24h" });
    // A danger crash keeps its own place in the order (after few_sellers): only the warning is moved up.
    const crashed = computeSignals(facts({ pool: { ...pool(100), price_change_percentage: { h1: "-85" } as any } }), "fast");
    expect(crashed.find((s) => s.id === "price_crash")).toMatchObject({ severity: "danger" });
    expect(crashed.find((s) => s.id === "price_crash")!.headlineBefore).toBeUndefined();
    // The serialized signal carries neither helper field.
    const out = buildVerdict({ facts: warned, depth: "fast", resolvedFrom: "token", asOf: "x" }).signals.find((s) => s.id === "price_crash")!;
    expect(Object.keys(out).sort()).toEqual(["detail", "id", "severity", "source", "title", "value", "why"]);
  });

  it("a headline moved ahead of the order still names its signal to a client: by its title or its quoted value", () => {
    // Released clients keep a copy of HEADLINE_PRIORITY without `headlineBefore`. They look for the headline's flag
    // by title, then by a value the headline quotes as a whole token, and only then by that order, where
    // price_crash comes after few_sellers, impersonation, borrowed_name and mint_authority.
    const quotes = (headline: string, value: string | null) => {
      if (!value || value.length < 2) return false;
      for (let i = headline.indexOf(value); i >= 0; i = headline.indexOf(value, i + 1)) {
        const before = headline[i - 1];
        const after = headline[i + value.length];
        if ((before === undefined || !/[\p{L}\p{N}.]/u.test(before)) && (after === undefined || !/[\p{L}\p{N}]/u.test(after))) return true;
      }
      return false;
    };
    const clientPick = (v: ReturnType<typeof buildVerdict>) => {
      const flags = v.signals.filter((s) => s.severity === "danger" || s.severity === "warn");
      const h = v.verdict.headline;
      return (flags.find((s) => s.title.toLowerCase() === h.toLowerCase()) ?? flags.find((s) => quotes(h, s.value)))?.id ?? null;
    };
    const pool: Partial<PoolAttributes> = {
      price_change_percentage: { h1: "-76", h6: "5", h24: "63" } as any,
      transactions: { h1: { buys: 50, sells: 50 }, h24: { buys: 3000, sells: 900, buyers: 1000, sellers: 260 } },
    };
    // A warn crash next to a warn few_sellers and a look-alike warning.
    const f = facts({ pool, lookalike: { id: "x", name: "Other", symbol: "oth", rank: 10, sameTwitter: false } });
    const v = buildVerdict({ facts: f, depth: "fast", resolvedFrom: "token", asOf: "x" });
    const rich = computeSignals(f, "fast");
    expect(rich.find((s) => s.id === "few_sellers")?.severity).toBe("warn");
    expect(rich.find((s) => s.id === "impersonation")?.severity).toBe("warn");
    expect(v.verdict.headline).toBe("Price -76% in 1 hour");
    expect(clientPick(v)).toBe("price_crash");
    // Every signal that asks for a place of its own says which one it is in its headline.
    for (const s of rich.filter((x) => x.headlineBefore)) expect(s.headline === s.title || quotes(s.headline!, s.value), s.id).toBe(true);
    const drained = computeSignals(facts({ pool: { reserve_in_usd: "400" } }), "fast").find((s) => s.id === "liquidity")!;
    expect(drained.headlineBefore).toBe("few_sellers");
    expect(drained.headline === drained.title || quotes(drained.headline!, drained.value)).toBe(true);
  });
});

describe("v1.2 fake liquidity", () => {
  it.each([
    ["MONERO", V12.monero_fake, "$874M", 141_328],
    ["STELLAR", V12.stellar, "$1.8B", 59_240],
    ["HYPE", V12.hype, "$1.2B", 16_269],
    ["ETCHY", V12.etchy, "$130M", 0],
  ])("%s: fake_liquidity danger leads the headline; the fake reserve is left out of liquidity", async (_n, mint, claimed, real) => {
    for (const depth of ["fast", "full"] as const) {
      const v = await verdict(mint, depth);
      expect(v.verdict.level).toBe("DANGER");
      expect(sig(v, "fake_liquidity")).toMatchObject({ severity: "danger", value: claimed });
      expect(v.verdict.headline).toBe(`Pool claims ${claimed} of liquidity that is not real`);
      expect(Number(v.market.liquidityUsd)).toBe(real);
      expect(Number(v.market.liquidityUsd)).toBeLessThan(1_000_000);
    }
  });

  it("Starknet 3TGn: its pool is real today (both sides ~$86k), so no fake_liquidity; it is caught as an impersonator", async () => {
    const v = await verdict(V12.starknet, "full");
    expect(sev(v, "fake_liquidity")).toBeUndefined();
    expect(v.verdict.level).toBe("DANGER");
  });

  it("USDC's top pools are fake on the other token's side: excluded, but not USDC's fault", async () => {
    const v = await verdict(MINTS.usdc, "fast", Date.parse("2026-12-08T20:45:00Z"));
    expect(sev(v, "fake_liquidity")).toBeUndefined();
    expect(v.verdict.level).toBe("NO_RED_FLAGS");
  });

  it("rules: one-sided ≥ $100k, or a $100M+ reserve that is ≥ 90% token and trades < 1% of it a day; never a bonding curve", () => {
    const p = (o: Partial<PoolAttributes>, dex = "raydium-clmm") => mk(o, dex);
    expect(p({ reserve_in_usd: "130000", base_token_liquidity_usd: "130000", quote_token_liquidity_usd: "0" }).fake).toBe(true);
    expect(p({ reserve_in_usd: "90000", base_token_liquidity_usd: "90000", quote_token_liquidity_usd: "0" }).fake).toBe(false);
    expect(p({ reserve_in_usd: "200000000", base_token_liquidity_usd: "190000000", quote_token_liquidity_usd: "10000000", volume_usd: { h24: "1000000" } }).fake).toBe(true);
    expect(p({ reserve_in_usd: "200000000", base_token_liquidity_usd: "190000000", quote_token_liquidity_usd: "10000000", volume_usd: { h24: "5000000" } }).fake).toBe(false);
    expect(p({ reserve_in_usd: "200000", base_token_liquidity_usd: "100000", quote_token_liquidity_usd: "100000" }).fake).toBe(false);
    expect(p({ reserve_in_usd: "130000", base_token_liquidity_usd: "130000", quote_token_liquidity_usd: "0" }, "pump-fun").fake).toBe(false);
  });
});

describe("v1.2 established, issuer-backed, gt_score", () => {
  it("FUNNY (listed and verified, 8-day pool, CoinGecko rank 3640) is not established any more", async () => {
    const h = harness();
    const v = await verdict(LISTED.funny, "full", LISTS_NOW, h);
    expect(h.cg.calls.some((u) => u.includes("/api/v3/coins/funny-money-2"))).toBe(true);
    expect(sev(v, "gt_score")).toBeUndefined(); // a fair score is not shown for unestablished tokens
    expect(sev(v, "top40_share")).toBe("warn"); // not capped to info
    for (const s of v.signals) expect(s.why, s.id).not.toMatch(/long-listed/);
  });

  it("SKR keeps mint authority as a warning explained by the team, not as a stablecoin", async () => {
    for (const depth of ["fast", "full"] as const) {
      const v = await verdict(LISTED.skr, depth, LISTS_NOW);
      expect(sig(v, "mint_authority")).toMatchObject({ severity: "warn", why: expect.stringMatching(/team/) });
      expect(sig(v, "mint_authority").why).not.toMatch(/stablecoin|issuer/i);
      expect(v.verdict.level).toBe("NO_RED_FLAGS");
      expect(v.verdict.headline).toMatch(/^No major red flags in \d+ checks$/);
    }
  });

  it("mSOL: liquid staking (issuer-backed), low GeckoTerminal score capped to info -> NO_RED_FLAGS at both depths", async () => {
    for (const depth of ["fast", "full"] as const) {
      const v = await verdict(V12.msol, depth);
      expect(v.verdict.level, depth).toBe("NO_RED_FLAGS");
      expect(sig(v, "gt_score")).toMatchObject({ severity: "info", value: "35" });
      expect(sig(v, "mint_authority")).toMatchObject({ severity: "info", why: expect.stringMatching(/liquid-staking/) });
    }
  });

  it("few_sellers is info for established tokens (backtest: POPCAT 0.34, DRIFT 0.32 on one pool)", () => {
    const pool = { transactions: { h1: { buys: 50, sells: 50 }, h24: { buys: 400, sells: 300, buyers: 145, sellers: 47 } } };
    const listed = computeSignals(facts({ pool, info: { coingecko_coin_id: "drift-protocol", gt_verified: true } }), "fast");
    expect(listed.find((s) => s.id === "few_sellers")).toMatchObject({ severity: "info", why: expect.stringMatching(/Long-listed/) });
    expect(computeSignals(facts({ pool }), "fast").find((s) => s.id === "few_sellers")!.severity).toBe("warn");
  });

  it("'N checks' never counts an ok gt_score of a token that is not established", async () => {
    const v = await verdict(LISTED.funny, "fast", LISTS_NOW);
    expect(v.verdict.headline).toBe(`No major red flags in ${v.signals.length} checks`);
    expect(sev(v, "gt_score")).toBeUndefined();
  });
});

describe("v1.2 impersonation", () => {
  it("STELLAR and Starknet use the real coin's X account -> danger; HYPE and MONERO share the ticker/name -> warn", async () => {
    const cases: Array<[string, string, string]> = [
      [V12.stellar, "danger", "XLM"],
      [V12.starknet, "danger", "STRK"],
      [V12.hype, "warn", "HYPE"],
      [V12.monero_fake, "warn", "XMR"],
    ];
    for (const [mint, severity, value] of cases) {
      const v = await verdict(mint, "full");
      expect(sig(v, "impersonation"), mint).toMatchObject({ severity, value });
    }
  });

  it("fast depth only uses a cached search: nothing on a cold cache, the full result once cached", async () => {
    const h = harness();
    expect(sev(await verdict(V12.starknet, "fast", V12_NOW, h), "impersonation")).toBeUndefined();
    const before = h.cg.calls.length;
    expect(h.cg.calls.some((u) => u.includes("/api/v3/search"))).toBe(false);
    await verdict(V12.starknet, "full", V12_NOW, h);
    expect(h.cg.calls.length).toBeGreaterThan(before);
    // The full check rewrote the fast cache from the same facts (search now known).
    const fast = await verdict(V12.starknet, "fast", V12_NOW, h);
    expect(sev(fast, "impersonation")).toBe("danger");
  });

  it("not checked for established tokens", async () => {
    const h = harness();
    await verdict(LISTED.skr, "full", LISTS_NOW, h);
    expect(h.cg.calls.some((u) => u.includes("/api/v3/search"))).toBe(false);
  });
});

describe("v1.2 partial data guard", () => {
  it("info failing (or 429): partial, never NO_RED_FLAGS, cached 10 s", async () => {
    for (const status of [500, 429]) {
      const h = harness();
      h.cg.fail.info = status;
      const v = await verdict(MINTS.jup, "fast", Date.parse("2026-12-08T20:45:00Z"), h);
      expect(v.verdict.partial).toBe(true);
      expect(v.verdict.level).toBe("CAUTION");
      expect(v.verdict.headline).toBe(PARTIAL_HEADLINE);
      expect(v.cacheTtlSec).toBe(10);
      // Back after 11 s: recomputed.
      const n = h.cg.calls.length;
      h.cg.fail = {};
      h.clock.now += 11_000;
      const again = await verdict(MINTS.jup, "fast", h.clock.now, h);
      expect(h.cg.calls.length).toBeGreaterThan(n);
      expect(again.verdict).toMatchObject({ partial: false, level: "NO_RED_FLAGS" });
    }
  });

  it("the CoinGecko coin record failing for a token that needs it is partial too", async () => {
    const h = harness();
    h.cg.fail.coin_seeker = 429;
    const v = await verdict(LISTED.skr, "fast", LISTS_NOW, h);
    expect(v.verdict.partial).toBe(true);
    expect(v.verdict.level).not.toBe("NO_RED_FLAGS");
  });

  it("DANGER stays DANGER when partial; a complete verdict says partial: false", async () => {
    const h = harness();
    h.cg.fail.info = 500;
    expect((await verdict(V12.etchy, "full", V12_NOW, h)).verdict).toMatchObject({ partial: true, level: "DANGER" });
    expect((await verdict(V12.etchy, "fast")).verdict.partial).toBe(false);
  });
});

describe("v1.2 full-depth signals", () => {
  it("drawdown: UBF closes 97% below its 7-day peak -> danger", async () => {
    const v = await verdict(V12.ubf, "full");
    expect(sig(v, "drawdown")).toMatchObject({ severity: "danger", source: "tokens/{mint}/ohlcv/hour" });
  });

  it("drawdown thresholds; skipped for established tokens; first candle ignored", () => {
    const closes = (xs: number[]) => xs.map((c, i) => [1_800_000_000 + i * 3600, c] as [number, number]);
    const dd = (xs: number[], info: Partial<InfoAttrs> = {}) => S.drawdown(facts({ closes: closes(xs), info }))?.severity ?? null;
    expect(dd([1000, 10, 10, 10, 10, 10, 3])).toBe("ok"); // the 1000 launch candle is skipped: 10 -> 3 is -70%
    expect(dd([1, 10, 9, 8, 7, 6, 2.5])).toBe("warn"); // -75%
    expect(dd([1, 10, 9, 8, 7, 6, 1])).toBe("danger"); // -90%
    expect(dd([1, 10, 9, 8, 7, 6, 5])).toBe("ok");
    expect(dd([1, 10, 9, 8, 7, 6, 1], { coingecko_coin_id: "x", gt_verified: true })).toBeNull();
    expect(S.drawdown(facts({ closes: null }))).toBeNull();
  });

  it("drawdown reuses the chart cache when the hourly chart was just served", async () => {
    const h = harness();
    h.clock.now = V12_NOW;
    // What GET /chart?tf=hour caches (route format): 30 hourly candles, peak 10, last close 0.5.
    const candles = Array.from({ length: 30 }, (_, i) => [1_800_000_000 + i * 3600, "1", "1", "1", i === 29 ? "0.5" : i === 10 ? "10" : "5", "100"]);
    // Short-lived responses live in the edge cache (Cache API double in tests).
    await h.edge.put(`chart:hour:${V12.ubf}`, JSON.stringify({ v: { mint: V12.ubf, pool: "p", tf: "hour", candles }, exp: V12_NOW + 300_000 }), 300);
    const v = await verdict(V12.ubf, "full", V12_NOW, h);
    expect(h.cg.calls.some((u) => u.includes(`/tokens/${V12.ubf}/ohlcv/hour`))).toBe(false);
    expect(sig(v, "drawdown")).toMatchObject({ severity: "danger", value: "-95%" });
  });

  it("lp_unlocked: young constant-product pool, not launchpad-made, < 50% locked", () => {
    const young = { pool_created_at: new Date(V12_NOW - 2 * 86_400_000).toISOString() };
    const lp = (locked: string | null, o: { dex?: string; pool?: Partial<PoolAttributes>; info?: Partial<InfoAttrs> } = {}) =>
      S.lpUnlocked(facts({ dex: o.dex ?? "pumpswap", pool: { ...young, ...o.pool }, info: o.info, poolDetail: { address: "p", locked_liquidity_percentage: locked } }))?.severity ?? null;
    expect(lp("0.0000001")).toBe("warn");
    expect(lp("49")).toBe("warn");
    expect(lp("100")).toBe("ok");
    expect(lp(null)).toBeNull();
    expect(lp("0", { dex: "meteora" })).toBeNull(); // DLMM: no LP tokens to lock
    expect(lp("0", { pool: { pool_created_at: new Date(V12_NOW - 8 * 86_400_000).toISOString() } })).toBeNull();
    expect(lp("0", { info: { launchpad_details: { completed: true, migrated_destination_pool_address: "x" } } })).toBeNull();
  });

  it("top40_share: top 40 wallets minus pools > 80% warns", () => {
    const t40 = (d: Record<string, string | null>) => S.top40Share(facts({ info: { holders: { distribution_percentage: d } } }))?.severity ?? null;
    expect(t40({ top_10: "50", "11_20": "20", "21_40": "11" })).toBe("warn");
    expect(t40({ top_10: "50", "11_20": "20", "21_40": "10" })).toBe("ok");
    expect(t40({ top_10: "100", "11_20": null, "21_40": null })).toBe("warn");
    expect(t40({ top_10: null })).toBeNull();
  });
});

describe("v1.2 main pool hysteresis", () => {
  const pool = (address: string, reserve: number) =>
    mk({ address, reserve_in_usd: String(reserve), base_token_liquidity_usd: String(reserve / 2), quote_token_liquidity_usd: String(reserve / 2) });
  it("keeps the previous main pool unless another is at least 1.5x deeper", () => {
    const a = pool("A", 100_000);
    const b = pool("B", 140_000);
    expect(mainPoolOf([a, b])!.address).toBe("B");
    expect(mainPoolOf([a, b], "A")!.address).toBe("A");
    expect(mainPoolOf([a, pool("B", 150_000)], "A")!.address).toBe("B");
    expect(mainPoolOf([a, b], "gone")!.address).toBe("B");
  });

  it("the verdict remembers its main pool between computations (isolate memory, no KV write)", async () => {
    const h = harness();
    await verdict(MINTS.bonk, "fast", Date.parse("2026-12-08T20:45:00Z"), h);
    expect(h.kv.store.has(`mainpool:${MINTS.bonk}`)).toBe(false);
    const first = h.cg.calls.length;
    // A second computation (verdict cache expired) still finds the remembered pool: the result is stable.
    const again = await verdict(MINTS.bonk, "fast", Date.parse("2026-12-08T20:47:00Z"), h);
    expect(h.cg.calls.length).toBeGreaterThan(first);
    expect(again.market.mainPool).not.toBeNull();
  });
});

// ---------------------------------------------------------------- property: full never below fast

const MINT = "Prop111111111111111111111111111111111111111";

function mk(o: Partial<PoolAttributes>, dex = "raydium"): PoolView {
  return poolView(
    {
      attributes: { address: "PooL111111111111111111111111111111111111111", ...o },
      relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: dex } } },
    },
    MINT,
  );
}

function facts(o: Omit<Partial<Facts>, "info"> & { pool?: Partial<PoolAttributes>; dex?: string; info?: Partial<InfoAttrs> | null } = {}): Facts {
  const p = o.mainPool !== undefined ? o.mainPool : mk({
    pool_created_at: new Date(V12_NOW - 30 * 86_400_000).toISOString(),
    reserve_in_usd: "200000",
    base_token_liquidity_usd: "100000",
    quote_token_liquidity_usd: "100000",
    transactions: { h1: { buys: 50, sells: 50 }, h24: { buys: 500, sells: 500, buyers: 300, sellers: 300 } },
    ...o.pool,
  }, o.dex);
  const { pool: _p, dex: _d, info, ...rest } = o;
  return {
    mint: MINT,
    now: V12_NOW,
    token: { address: MINT, name: "Prop", symbol: "PROP", fdv_usd: "1000000", total_reserve_in_usd: "100000" },
    info: info === null ? null : ({ address: MINT, gt_score: 60, mint_authority: "no", freeze_authority: "no", is_honeypot: "no", holders: { distribution_percentage: { top_10: "20", "11_20": "10", "21_40": "10" } }, ...info } as InfoAttrs),
    pools: p ? [p] : [],
    mainPool: p,
    poolDetail: null,
    topHolders: null,
    holdersChart: null,
    topTraders: null,
    trades: null,
    liquidityEvents: null,
    ...rest,
  };
}

/** Deterministic PRNG (mulberry32). */
function rng(seed: number) {
  return () => {
    seed |= 0;
    seed = (seed + 0x6d2b79f5) | 0;
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const LEVEL_RANK: Record<Level, number> = { UNKNOWN: 0, NO_RED_FLAGS: 1, CAUTION: 2, DANGER: 3 };

describe("property: level(full) >= level(fast) on the same facts", () => {
  it("holds for 600 random fact sets, before the fastLevel floor is applied", () => {
    const r = rng(1210);
    const pick = <T,>(xs: readonly T[]) => xs[Math.floor(r() * xs.length)]!;
    const n = (lo: number, hi: number) => lo + r() * (hi - lo);
    for (let i = 0; i < 600; i++) {
      const reserve = 10 ** n(2, 7);
      const tokenShare = pick([0.5, 0.5, 0.3, 0.99, 0.999]);
      const buyers = Math.floor(10 ** n(0, 4));
      const created = V12_NOW - 10 ** n(-2, 3.5) * 3_600_000;
      const pool = mk(
        {
          pool_created_at: new Date(created).toISOString(),
          reserve_in_usd: String(reserve),
          base_token_liquidity_usd: String(reserve * tokenShare),
          quote_token_liquidity_usd: String(reserve * (1 - tokenShare)),
          base_token_balance: String(n(0, 6e8)),
          volume_usd: { h24: String(reserve * n(0, 5)) },
          price_change_percentage: { h1: String(n(-60, 60)), h6: String(n(-95, 400)), h24: String(n(-99, 3000)) },
          transactions: {
            h1: { buys: Math.floor(n(0, 200)), sells: Math.floor(n(0, 400)) },
            h24: { buys: buyers * 3, sells: Math.floor(n(0, buyers * 3)), buyers, sellers: Math.floor(n(0, buyers)) },
          },
        },
        pick(["raydium", "pumpswap", "orca", "meteora", "pump-fun", "raydium-clmm"]),
      );
      const listed = r() < 0.4;
      const top10 = n(5, 100);
      const f = facts({
        mainPool: pool.anomalous ? null : pool,
        pools: [pool],
        token: { address: MINT, name: "Prop", symbol: "PROP", fdv_usd: String(reserve * 10 ** n(0, 4)), total_reserve_in_usd: String(reserve / 2), normalized_total_supply: "1000000000" } as any,
        info: {
          gt_score: n(5, 95),
          gt_verified: listed && r() < 0.7,
          coingecko_coin_id: listed ? "prop" : null,
          mint_authority: pick(["yes", "no", null]),
          freeze_authority: pick(["yes", "no", null]),
          is_honeypot: pick(["yes", "no", "unknown"]),
          developer_holding_percentage: String(n(0, 40)),
          launchpad_details: pick([null, { completed: false, graduation_percentage: 30 }, { completed: true }]),
          holders: { distribution_percentage: { top_10: String(top10), "11_20": String(n(0, 100 - top10) / 2), "21_40": String(n(0, 100 - top10) / 2) } },
        },
        coin: listed ? { id: "prop", symbol: "prop", name: "Prop", rank: pick([null, 50, 900, 5000]), categories: pick([[], ["Stablecoins"], ["Meme"]]), twitter: null, solanaMint: null } : null,
        lookalike: pick([undefined, null, { id: "x", name: "X", symbol: "x", rank: 10, sameTwitter: r() < 0.5 }]),
      });
      // Full-only facts, random too.
      const full: Facts = {
        ...f,
        poolDetail: { address: "p", locked_liquidity_percentage: String(n(0, 100)), buy_volume_usd: { h1: String(n(0, 1e5)) }, sell_volume_usd: { h1: String(n(0, 1e5)) } },
        topHolders: { data: { id: "x", type: "t", attributes: { holders: Array.from({ length: 12 }, (_, k) => ({ rank: k + 1, address: `H${k}`, label: pick([null, null, "LP", "Raydium Authority V4"]), percentage: String(n(0, 30)), unrealized_pnl_percentage: String(n(-100, 5000)) })) } } },
        holdersChart: { data: { id: "x", type: "t", attributes: { token_holders_list: [[new Date(V12_NOW - 48 * 3_600_000).toISOString(), 1000], [new Date(V12_NOW - 24 * 3_600_000).toISOString(), Math.floor(n(500, 1500))], [new Date(V12_NOW).toISOString(), Math.floor(n(500, 1500))]] } } },
        closes: Array.from({ length: 30 }, (_, k) => [1_800_000_000 + k * 3600, n(0.01, 10)] as [number, number]),
      };
      const fast = buildVerdict({ facts: f, depth: "fast", resolvedFrom: "token", asOf: "2026-12-10T00:00:00Z" });
      const raw = buildVerdict({ facts: full, depth: "full", resolvedFrom: "token", asOf: "2026-12-10T00:00:00Z" });
      expect(LEVEL_RANK[raw.verdict.level], `case ${i}: fast ${fast.verdict.level}, full ${raw.verdict.level}`).toBeGreaterThanOrEqual(LEVEL_RANK[fast.verdict.level]);
      // Every fast signal is in the full verdict with the same severity (top10_share too: the labelled top-holder
      // list adds to its detail and to top_holders_labeled, never lowers it).
      const fullRich = computeSignals(full, "full");
      const fullSev = new Map(fullRich.map((s) => [s.id, s.severity]));
      for (const s of computeSignals(f, "fast")) expect(fullSev.get(s.id), `case ${i}: ${s.id}`).toBe(s.severity);
      // And the floor holds whatever happens.
      const floored = buildVerdict({ facts: full, depth: "full", resolvedFrom: "token", asOf: "x", fast: { level: fast.verdict.level, headline: fast.verdict.headline } });
      expect(floored.verdict.level).toBe(maxLevel(raw.verdict.level, fast.verdict.level));
      expect(floored.verdict.fastLevel).toBe(fast.verdict.level);
      // A DANGER verdict always shows a danger signal, and its headline is one of theirs.
      if (floored.verdict.level === "DANGER") {
        const dangers = fullRich.filter((s) => s.severity === "danger");
        expect(dangers.length, `case ${i}`).toBeGreaterThan(0);
        expect(dangers.map((s) => s.headline), `case ${i}`).toContain(floored.verdict.headline);
      }
    }
  }, 30_000); // 600 full engine runs: ~2 s alone, slower on a loaded machine

  it("STRN-like facts (stale LP label, 76% top 10, 23% live in the pool) stay DANGER at both depths", () => {
    const t = fixture("v12/strn", "token");
    const info = fixture("v12/strn", "info").data.attributes;
    const pools = t.included.map((p: any) => poolView(p, V12.strn));
    const f: Facts = { ...facts({ info }), token: t.data.attributes, pools, mainPool: mainPoolOf(pools) };
    const fast = buildVerdict({ facts: f, depth: "fast", resolvedFrom: "token", asOf: "x" });
    const full = buildVerdict({ facts: { ...f, topHolders: fixture("v12/strn", "top_holders") }, depth: "full", resolvedFrom: "token", asOf: "x", fast: { level: fast.verdict.level, headline: fast.verdict.headline } });
    expect([fast.verdict.level, full.verdict.level]).toEqual(["DANGER", "DANGER"]);
    expect(full.signals.find((s) => s.id === "top10_share")!.severity).toBe("danger");
  });
});

describe("established tokens: sell pressure needs a falling price", () => {
  const listed = { coingecko_coin_id: "x", gt_verified: true };
  const sells = (h1: string) =>
    facts({
      info: listed,
      pool: {
        pool_created_at: new Date(V12_NOW - 200 * 86_400_000).toISOString(),
        reserve_in_usd: "2000000",
        base_token_liquidity_usd: "1000000",
        quote_token_liquidity_usd: "1000000",
        price_change_percentage: { m5: "0", h1, h6: "0", h24: "0" } as any,
        transactions: { h1: { buys: 10, sells: 310 }, h24: { buys: 900, sells: 900, buyers: 300, sellers: 300 } } as any,
        volume_usd: { h1: "50000", h24: "1000000" } as any,
      },
    });
  const sev = (f: Facts) => computeSignals(f, "fast").find((s) => s.id === "sell_pressure")?.severity;

  it("bot-driven sells on a flat price are only a note", () => {
    expect(sev(sells("-1"))).toBe("info");
  });
  it("heavy selling while the price falls stays a warning or worse", () => {
    expect(["warn", "danger"]).toContain(sev(sells("-15")));
  });
});
