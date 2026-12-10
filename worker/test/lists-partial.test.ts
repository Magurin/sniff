// List tiles and partial verdicts (contract v1.2 `verdict.partial`): a fast verdict raised to CAUTION only because a
// core call failed ("Some checks could not run right now") shows no badge in Discover, Search and wallet lists, which
// keep their bodies for minutes; a partial verdict whose level comes from real signals keeps its badge.
// Fixtures: test/fixtures/cg/lists/search_pools_wif.json and lists/tokens/*.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { applyVerdict, failedOnlyBadge, itemFromPool, type TokenListItem } from "../src/lists/items";
import { PARTIAL_HEADLINE } from "../src/verdict/engine";
import type { VerdictResponse } from "../src/verdict/types";
import { FIXTURES, harness, MINTS, NOW } from "./helpers";

const V12_NOW = Date.parse(readFileSync(join(FIXTURES, "lists", "RECORDED_AT_V12"), "utf8").trim());
const WIF = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm";

type H = ReturnType<typeof harness>;

/** Workers Paid limit, so that every matching search result is graded. */
function at(now: number): H {
  const h = harness({ env: { SUBREQUEST_LIMIT: "1000" } });
  h.clock.now = now;
  return h;
}

async function fastVerdict(h: H, mint: string): Promise<VerdictResponse> {
  const r = await h.get(`/v1/token/${mint}/verdict?depth=fast`);
  expect(r.status).toBe(200);
  return (await r.json()) as VerdictResponse;
}

function blankItem(mint: string): TokenListItem {
  return itemFromPool({ id: "solana_pool", type: "pool", attributes: { address: "pool", name: "X / SOL" } } as any, mint, undefined);
}

const USDT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB";
/** An address the recordings do not hold. */
const UNLISTED = "7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU";
const SOL = "So11111111111111111111111111111111111111112";

/**
 * Answers the token and info calls of `mint` with a synthetic token the recordings do not hold: active mint and
 * freeze authority, CoinGecko coin id `coinId`, one deep two-year-old Orca pool against SOL. Everything else as
 * recorded (its coin record is a 404 unless `h.cg.fail` says otherwise).
 */
function serveToken(h: H, mint: string, o: { symbol: string; name: string; coinId: string; verified: boolean }): void {
  const pool = {
    id: "solana_9wFFyRfZBsuAha4YcuxcXLKwMxJR43S7fPfQLusDBzvT",
    type: "pool",
    attributes: {
      address: "9wFFyRfZBsuAha4YcuxcXLKwMxJR43S7fPfQLusDBzvT",
      name: `${o.symbol} / SOL`,
      pool_created_at: new Date(NOW - 730 * 86_400_000).toISOString(),
      reserve_in_usd: "20000000",
      base_token_liquidity_usd: "10000000",
      quote_token_liquidity_usd: "10000000",
      base_token_balance: "10000000",
      price_change_percentage: { m5: "0", h1: "0", h6: "0.01", h24: "-0.02" },
      transactions: { h1: { buys: 400, sells: 410, buyers: 200, sellers: 205 }, h24: { buys: 9000, sells: 9100, buyers: 3000, sellers: 3100 } },
      volume_usd: { h24: "30000000" },
    },
    relationships: { base_token: { data: { id: `solana_${mint}` } }, quote_token: { data: { id: `solana_${SOL}` } }, dex: { data: { id: "orca" } } },
  };
  const common = { address: mint, name: o.name, symbol: o.symbol, decimals: 6, coingecko_coin_id: o.coinId };
  const token = {
    data: {
      id: `solana_${mint}`,
      type: "token",
      attributes: { ...common, normalized_total_supply: "2000000000", price_usd: "1", fdv_usd: "2000000000", total_reserve_in_usd: "40000000", volume_usd: { h24: "60000000" } },
    },
    included: [pool],
  };
  const info = {
    data: {
      id: `solana_${mint}`,
      type: "token",
      attributes: {
        ...common,
        gt_score: 85,
        gt_verified: o.verified,
        mint_authority: "Q6XprfkF8RQQKoQVG33xT88H7wi8Uk1B1CC7YAs69Gi",
        freeze_authority: "Q6XprfkF8RQQKoQVG33xT88H7wi8Uk1B1CC7YAs69Gi",
        is_honeypot: "no",
        developer_holding_percentage: null,
        holders: { count: 2_400_000, distribution_percentage: { top_10: "35", "11_20": "8", "21_40": "7", rest: "50" } },
      },
    },
  };
  const inner = h.cg.fetch;
  h.cg.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input instanceof Request ? input.url : input);
    const path = new URL(url).pathname;
    const body = path.endsWith(`/tokens/${mint}`) ? token : path.endsWith(`/tokens/${mint}/info`) ? info : null;
    if (!body) return inner(input, init);
    h.cg.calls.push(url);
    return new Response(JSON.stringify(body), { status: 200 });
  }) as typeof fetch;
}

describe("partial verdicts in lists", () => {
  it("a level raised only by a failed call: no badge; a partial DANGER: keeps its badge", async () => {
    const h = at(V12_NOW);
    h.cg.fail.info = 500;
    const raised = await fastVerdict(h, WIF);
    expect(raised.verdict).toMatchObject({ partial: true, level: "CAUTION", headline: PARTIAL_HEADLINE });
    expect(failedOnlyBadge(raised)).toBe(true);
    const item = blankItem(WIF);
    applyVerdict(item, raised);
    expect(item.level).toBeNull();
    expect(item.headline).toBeNull();
    // The rest of the tile still comes from the verdict's market.
    expect(item.liquidityUsd).toBe(raised.market.liquidityUsd);

    // The same verdict at DANGER from its own signals (partial or not): the badge stays.
    const danger: VerdictResponse = { ...raised, verdict: { ...raised.verdict, level: "DANGER", headline: "Liquidity can be pulled" } };
    expect(failedOnlyBadge(danger)).toBe(false);
    const dangerItem = blankItem(WIF);
    applyVerdict(dangerItem, danger);
    expect(dangerItem).toMatchObject({ level: "DANGER", headline: "Liquidity can be pulled" });

    // A complete verdict is shown as it is.
    h.cg.fail = {};
    h.clock.now += 61_000;
    const full = await fastVerdict(h, WIF);
    expect(full.verdict.partial).toBe(false);
    const fullItem = blankItem(WIF);
    applyVerdict(fullItem, full);
    expect(fullItem.level).toBe(full.verdict.level);
  });

  it("search with token info failing: only the tiles raised by the failure lose their badge", async () => {
    const h = at(V12_NOW);
    h.cg.fail.info = 500;
    const r = await h.get("/v1/search?q=wif");
    expect(r.status).toBe(200);
    const body = (await r.json()) as { items: TokenListItem[] };
    let blanked = 0;
    let kept = 0;
    for (const item of body.items) {
      // Each graded item's verdict is cached (partial: 10 s), so this is the verdict the tile was graded with.
      const before = h.cg.calls.length;
      const res = await h.get(`/v1/token/${item.mint}/verdict?depth=fast`);
      if (res.status !== 200 || h.cg.calls.length !== before) continue; // not graded by the search
      const v = (await res.json()) as VerdictResponse;
      expect(v.verdict.partial, item.symbol).toBe(true);
      if (v.verdict.headline === PARTIAL_HEADLINE) {
        expect(item, item.symbol).toMatchObject({ level: null, headline: null });
        blanked++;
      } else {
        expect(item, item.symbol).toMatchObject({ level: v.verdict.level, headline: v.verdict.headline });
        expect(["DANGER", "CAUTION"]).toContain(item.level);
        kept++;
      }
    }
    // $WIF itself (no red flags of its own) is blanked; copies flagged by their own signals keep the badge.
    expect(body.items.find((i) => i.mint === WIF)).toMatchObject({ level: null, headline: null });
    expect(blanked).toBeGreaterThan(0);
    expect(kept).toBeGreaterThan(0);
  });

  it("USDC and USDT with the coin record lost inside the request (599): no badge instead of DANGER / CAUTION 'Mint authority is still active'", async () => {
    // USDC as recorded: its listed pools are other tokens' fake-reserve pools, so it has no main pool.
    const h = at(NOW);
    h.cg.fail["coin_usd-coin"] = 599;
    const usdc = await fastVerdict(h, MINTS.usdc);
    expect(usdc.market.mainPool).toBeNull();
    expect(usdc.verdict).toMatchObject({ partial: true, level: "CAUTION", headline: PARTIAL_HEADLINE });
    expect(failedOnlyBadge(usdc)).toBe(true);
    const usdcItem = blankItem(MINTS.usdc);
    applyVerdict(usdcItem, usdc);
    expect(usdcItem).toMatchObject({ level: null, headline: null });

    // USDT with a deep, old main pool: before, the project rule left two warnings ("Mint authority is still active").
    const t = at(NOW);
    serveToken(t, USDT, { symbol: "USDT", name: "Tether USD", coinId: "tether", verified: true });
    t.cg.fail.coin_tether = 599;
    const usdt = await fastVerdict(t, USDT);
    expect(t.cg.calls.some((u) => u.includes("/api/v3/coins/tether"))).toBe(true);
    expect(usdt.market.mainPool).toMatchObject({ dex: "orca" });
    expect(usdt.verdict).toMatchObject({ partial: true, level: "CAUTION", headline: PARTIAL_HEADLINE });
    expect(usdt.signals.filter((s) => s.severity === "danger" || s.severity === "warn")).toEqual([]);
    for (const id of ["mint_authority", "freeze_authority"]) {
      expect(usdt.signals.find((s) => s.id === id), id).toMatchObject({ severity: "info", why: expect.stringMatching(/^Could not confirm right now/) });
    }
    const usdtItem = blankItem(USDT);
    applyVerdict(usdtItem, usdt);
    expect(usdtItem).toMatchObject({ level: null, headline: null });
  });

  it("the coin record lost for a token GeckoTerminal does not verify: mint authority stays a danger, and the badge stays", async () => {
    const h = at(NOW);
    serveToken(h, UNLISTED, { symbol: "USDT", name: "Tether USD", coinId: "tether", verified: false });
    h.cg.fail.coin_tether = 599;
    const v = await fastVerdict(h, UNLISTED);
    expect(v.verdict).toMatchObject({ partial: true, level: "DANGER", headline: "Mint authority is still active" });
    expect(v.signals.find((s) => s.id === "mint_authority")).toMatchObject({ severity: "danger", why: expect.stringMatching(/print new tokens/) });
    expect(v.signals.find((s) => s.id === "freeze_authority")?.severity).toBe("warn");
    const item = blankItem(UNLISTED);
    applyVerdict(item, v);
    expect(item).toMatchObject({ level: "DANGER", headline: "Mint authority is still active" });

    // Verified, and the record answers "no such coin" (404, not a failure): nothing is missing, so the usual rules grade it.
    const known = at(NOW);
    serveToken(known, UNLISTED, { symbol: "TKN", name: "Token", coinId: "tether", verified: true });
    const complete = await fastVerdict(known, UNLISTED);
    expect(complete.verdict).toMatchObject({ partial: false, level: "CAUTION", headline: "Mint authority is still active" });
    expect(complete.signals.find((s) => s.id === "mint_authority")).toMatchObject({ severity: "warn", why: expect.stringMatching(/project's team/) });
  });
});
