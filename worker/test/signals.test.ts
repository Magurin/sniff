import { describe, expect, it } from "vitest";
import type { PoolAttributes, TokenAttributes } from "../src/coingecko/types";
import { buildVerdict, computeSignals, headlineOf, levelOf, scoreOf, sortSignals, youngPoolFloor } from "../src/verdict/engine";
import { mainPoolOf, poolView, sellImpactPct } from "../src/verdict/pools";
import * as S from "../src/verdict/signals";
import type { Facts, InfoAttrs } from "../src/verdict/signals";
import type { RichSignal, Severity } from "../src/verdict/types";
import { fixture, MINTS, NOW } from "./helpers";

const MINT = "Sniff1111111111111111111111111111111111111";
const H = 3_600_000;

function pool(over: Partial<PoolAttributes> = {}, dex = "raydium"): ReturnType<typeof poolView> {
  return poolView(
    {
      attributes: {
        address: "PooL111111111111111111111111111111111111111",
        name: "TKN / SOL",
        pool_created_at: new Date(NOW - 30 * 24 * H).toISOString(),
        reserve_in_usd: "200000",
        base_token_liquidity_usd: "100000",
        quote_token_liquidity_usd: "100000",
        price_change_percentage: { m5: "0", h1: "0", h24: "0" },
        transactions: { h1: { buys: 50, sells: 50, buyers: 40, sellers: 40 }, h24: { buys: 500, sells: 500, buyers: 300, sellers: 300 } },
        ...over,
      },
      relationships: { base_token: { data: { id: `solana_${MINT}` } }, quote_token: { data: { id: "solana_So11111111111111111111111111111111111111112" } }, dex: { data: { id: dex } } },
    },
    MINT,
  );
}

function facts(o: { token?: Partial<TokenAttributes>; info?: Partial<InfoAttrs> | null; pool?: Partial<PoolAttributes>; dex?: string; noPools?: boolean } & Partial<Omit<Facts, "token" | "info">> = {}): Facts {
  const p = o.noPools ? null : pool(o.pool, o.dex);
  return {
    mint: MINT,
    now: NOW,
    token: { address: MINT, name: "Token", symbol: "TKN", decimals: 6, price_usd: "1", fdv_usd: "1000000", total_reserve_in_usd: "100000", volume_usd: { h24: "5000" }, ...o.token },
    info: o.info === null ? null : ({ address: MINT, gt_score: 60, gt_verified: false, coingecko_coin_id: null, mint_authority: "no", freeze_authority: "no", is_honeypot: "no", developer_holding_percentage: "1", holders: { count: 1000, distribution_percentage: { top_10: "20", "11_20": "10", "21_40": "10", rest: "60" } }, ...o.info } as InfoAttrs),
    pools: p ? [p] : [],
    mainPool: p,
    poolDetail: o.poolDetail ?? null,
    topHolders: o.topHolders ?? null,
    holdersChart: o.holdersChart ?? null,
    topTraders: o.topTraders ?? null,
    trades: o.trades ?? null,
    liquidityEvents: o.liquidityEvents ?? null,
    coin: o.coin ?? null,
    lookalike: o.lookalike,
    closes: o.closes ?? null,
  };
}

const sevOf = (s: RichSignal | null) => s?.severity ?? null;

describe("fast signals", () => {
  it.each([
    ["no", "ok"],
    ["yes", "danger"],
    ["7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU", "danger"],
    [null, null],
    ["unknown", null],
  ] as const)("mint_authority %s -> %s", (v, want) => {
    expect(sevOf(S.mintAuthority(facts({ info: { mint_authority: v } })))).toBe(want);
  });

  it.each([["no", "ok"], ["yes", "warn"], [null, null]] as const)("freeze_authority %s -> %s", (v, want) => {
    expect(sevOf(S.freezeAuthority(facts({ info: { freeze_authority: v } })))).toBe(want);
  });

  it.each([["yes", "danger"], ["no", "ok"], ["unknown", null], [true, "danger"]] as const)("honeypot %s -> %s", (v, want) => {
    expect(sevOf(S.honeypot(facts({ info: { is_honeypot: v } })))).toBe(want);
  });

  it.each([["9999", "danger"], ["10000", "warn"], ["49999", "warn"], ["50000", "ok"]] as const)("liquidity $%s -> %s", (r, want) => {
    expect(sevOf(S.liquidity(facts({ pool: { reserve_in_usd: r } })))).toBe(want);
  });

  it("liquidity falls back to total reserve when every pool is anomalous", () => {
    const f = facts({ token: { total_reserve_in_usd: "5000" } });
    f.mainPool = null;
    const s = S.liquidity(f)!;
    expect(s.severity).toBe("danger");
    expect(s.headline).toMatch(/its pools/);
  });

  it.each([[0.5, "danger"], [1.5, "warn"], [23, "warn"], [25, "ok"]] as const)("pool age %sh -> %s", (h, want) => {
    expect(sevOf(S.poolAge(facts({ pool: { pool_created_at: new Date(NOW - h * H).toISOString() } })))).toBe(want);
  });

  it.each([["30", "ok"], ["30.1", "warn"], ["50", "warn"], ["50.1", "danger"], [null, null]] as const)("top10 %s%% -> %s", (v, want) => {
    expect(sevOf(S.top10Share(facts({ info: { holders: { count: null, distribution_percentage: v === null ? null : { top_10: v } } } })))).toBe(want);
  });

  it.each([["10", "ok"], ["10.5", "warn"], ["20.5", "danger"], [null, null]] as const)("dev share %s%% -> %s", (v, want) => {
    expect(sevOf(S.devShare(facts({ info: { developer_holding_percentage: v } })))).toBe(want);
  });

  it("sell pressure is graded on trade counts at both depths; volume only adds context", () => {
    const tx = (buys: number, sells: number) => ({ transactions: { h1: { buys, sells } } });
    expect(sevOf(S.sellPressure(facts({ pool: tx(10, 20) })))).toBe("ok");
    expect(sevOf(S.sellPressure(facts({ pool: tx(10, 21) })))).toBe("warn");
    expect(sevOf(S.sellPressure(facts({ pool: { ...tx(5, 25), price_change_percentage: { h1: "-10" } } })))).toBe("warn");
    expect(sevOf(S.sellPressure(facts({ pool: { ...tx(5, 25), price_change_percentage: { h1: "-35" } } })))).toBe("danger");
    expect(S.sellPressure(facts({ pool: tx(2, 10) }))).toBeNull(); // too little activity
    // Same counts (50/50) with a lopsided volume breakdown from the pool detail: same grade, volume in the text.
    const full = S.sellPressure(facts({ poolDetail: { address: "x", buy_volume_usd: { h1: "1000" }, sell_volume_usd: { h1: "3000" } } }))!;
    expect(full.severity).toBe("ok");
    expect(full.detail).toMatch(/By volume, \$3k was sold and \$1k bought/);
    expect(full.source).toBe("tokens/{mint}?include=top_pools");
  });

  it.each([["10000000", "ok"], ["10000001", "warn"], ["50000001", "danger"]] as const)("FDV %s / $100k liquidity -> %s", (fdv, want) => {
    expect(sevOf(S.fdvToLiquidity(facts({ token: { fdv_usd: fdv } })))).toBe(want);
  });

  it.each([[14, "danger"], [19.74, "warn"], [39, "warn"], [40, null], [null, null]] as const)("gt_score %s -> %s", (v, want) => {
    expect(sevOf(S.gtScore(facts({ info: { gt_score: v } })))).toBe(want);
  });

  it("gt_score: a fair score is shown (and counted) only for established tokens; for them a low one is info", () => {
    const listed = { coingecko_coin_id: "x", gt_verified: true };
    expect(sevOf(S.gtScore(facts({ info: { gt_score: 60, ...listed } })))).toBe("ok");
    expect(computeSignals(facts({ info: { gt_score: 35, ...listed } }), "fast").find((x) => x.id === "gt_score")).toMatchObject({ severity: "info", why: expect.stringMatching(/long-listed/) });
    expect(computeSignals(facts({ info: { gt_score: 60 } }), "fast").find((x) => x.id === "gt_score")).toBeUndefined();
  });

  it("bonding_curve: info only while on the bonding curve (replaces launchpad)", () => {
    expect(sevOf(S.bondingCurve(facts({ info: { launchpad_details: { completed: false, graduation_percentage: 42 } } })))).toBe("info");
    expect(S.bondingCurve(facts({ info: { launchpad_details: { completed: true } } }))).toBeNull();
    expect(S.bondingCurve(facts())).toBeNull();
    // Thin liquidity is what a curve is: the headline names the cause.
    const curve = facts({ dex: "pump-fun", pool: { reserve_in_usd: "5000", base_token_liquidity_usd: "4900", quote_token_liquidity_usd: "100" } });
    expect(S.liquidity(curve)).toMatchObject({ severity: "danger", headline: "Still on a bonding curve" });
    expect(headlineOf(computeSignals(curve, "fast"), "DANGER")).toBe("Still on a bonding curve");
  });

  it("exit cost from pool composition (constant product over the quote side)", () => {
    expect(sellImpactPct(100_000, 1000)).toBeCloseTo(0.990, 3);
    expect(sellImpactPct(0, 1000)).toBeNull();
    // $1000 into a $19k quote side ~ 5% (boundary); $4k side ~ 20%
    expect(sevOf(S.exitCost(facts({ pool: { quote_token_liquidity_usd: "100000" } })))).toBe("ok");
    expect(sevOf(S.exitCost(facts({ pool: { quote_token_liquidity_usd: "15000" } })))).toBe("warn");
    expect(sevOf(S.exitCost(facts({ pool: { quote_token_liquidity_usd: "3000" } })))).toBe("danger");
  });

  it("exit cost is priced against the SOL/USDC side, not the token's side", () => {
    // Concentrated-liquidity pools are lopsided. Lots of token and little SOL: selling is expensive.
    const tokenHeavy = facts({ pool: { reserve_in_usd: "759000", base_token_liquidity_usd: "753000", quote_token_liquidity_usd: "6000" } });
    expect(tokenHeavy.mainPool!.exitLiqUsd).toBe(6000);
    expect(S.exitCost(tokenHeavy)).toMatchObject({ severity: "warn", value: "14%" });
    // Little token and lots of SOL: selling is cheap (the token-side formula said 5.9%).
    const solHeavy = facts({ pool: { reserve_in_usd: "259000", base_token_liquidity_usd: "15838", quote_token_liquidity_usd: "243336" } });
    expect(S.exitCost(solHeavy)).toMatchObject({ severity: "ok", value: "0.41%" });
    // Without composition: half the reserve, as before.
    const bare = facts({ pool: { reserve_in_usd: "40000", base_token_liquidity_usd: null, quote_token_liquidity_usd: null } });
    expect(bare.mainPool!.exitLiqUsd).toBe(20000);
    // A bonding curve prices over virtual reserves: its token side as reported, unchanged.
    const curve = facts({ dex: "pump-fun", pool: { reserve_in_usd: "5000", base_token_liquidity_usd: "4900", quote_token_liquidity_usd: "100" } });
    expect(curve.mainPool!.exitLiqUsd).toBe(4900);
  });

  it("exit cost uses the other side when the token is the quote token", () => {
    const p = poolView(
      {
        attributes: { address: "p", reserve_in_usd: "30000", base_token_liquidity_usd: "25000", quote_token_liquidity_usd: "5000" },
        relationships: { base_token: { data: { id: "solana_Other" } }, quote_token: { data: { id: `solana_${MINT}` } }, dex: { data: { id: "orca" } } },
      },
      MINT,
    );
    expect(p.tokenSide).toBe("quote");
    expect(p.tokenLiqUsd).toBe(5000);
    expect(p.exitLiqUsd).toBe(25000);
  });

  it("a drained pool: the stale reserve gives way to what its vaults hold", () => {
    // Kumar (Dpo18…) on 2026-12-10: PumpSwap pool listed at $24.1k, composition (and the vaults on chain) ~$0.
    const drained = { reserve_in_usd: "24118.4782", base_token_liquidity_usd: "0.0000002921706734619428", quote_token_liquidity_usd: "0.0000003043111546275853" };
    const f = facts({ dex: "pumpswap", pool: drained });
    expect(f.mainPool).toMatchObject({ drained: true });
    expect(f.mainPool!.reserveUsd).toBeLessThan(0.001);
    expect(S.liquidity(f)).toMatchObject({ severity: "danger", detail: expect.stringMatching(/^The main pool holds \$0 \(its listed reserve of \$24\.1k is out of date: the pool was emptied\)/) });
    expect(S.exitCost(f)).toMatchObject({ severity: "danger", value: "100%" });
    // A sane pool, and a lopsided but real one, keep the listed reserve.
    expect(pool().drained).toBe(false);
    expect(pool({ reserve_in_usd: "759000", base_token_liquidity_usd: "753000", quote_token_liquidity_usd: "6000" })).toMatchObject({ drained: false, reserveUsd: 759000 });
    // Bonding curves report virtual reserves: never treated as drained.
    expect(pool({ reserve_in_usd: "5000", base_token_liquidity_usd: "1", quote_token_liquidity_usd: "1" }, "pump-fun").drained).toBe(false);
  });

  it("unique buyers: warn below 0.2 buyers per buy", () => {
    const tx = (buys: number, buyers: number) => ({ transactions: { h24: { buys, buyers } } });
    expect(sevOf(S.uniqueBuyers(facts({ pool: tx(1000, 150) })))).toBe("warn");
    expect(S.uniqueBuyers(facts({ pool: tx(1000, 250) }))).toBeNull();
    expect(S.uniqueBuyers(facts({ pool: tx(20, 1) }))).toBeNull();
  });
});

describe("full-depth signals", () => {
  const holders = (list: Array<[string | null, string, string | null]>) =>
    ({ data: { id: "x", type: "top_holder", attributes: { holders: list.map(([label, percentage, pnl], i) => ({ rank: i + 1, address: `A${i}`, label, percentage, unrealized_pnl_percentage: pnl })) } } }) as Facts["topHolders"];

  it("holders trend: 24 h decline grades, 7 d change describes", () => {
    const chart = (pts: Array<[number, number]>) => ({ data: { id: "x", type: "t", attributes: { token_holders_list: pts.map(([h, c]) => [new Date(NOW - h * H).toISOString(), c] as [string, number]) } } });
    expect(sevOf(S.holdersTrend(facts({ holdersChart: chart([[168, 1000], [24, 1100], [0, 1105]]) })))).toBe("ok");
    expect(sevOf(S.holdersTrend(facts({ holdersChart: chart([[168, 1000], [24, 1100], [0, 1070]]) })))).toBe("warn");
    expect(sevOf(S.holdersTrend(facts({ holdersChart: chart([[168, 1000], [24, 1100], [0, 900]]) })))).toBe("danger");
    expect(sevOf(S.holdersTrend(facts({ holdersChart: chart([[168, 1000], [24, 1000], [0, 995]]) })))).toBe("ok"); // jitter
  });

  it("labeled pools/exchanges are excluded from top-10 refinement", () => {
    const f = facts({ topHolders: holders([["LP", "50", null], ["Raydium Authority V4", "10", null], [null, "5", null], ["Wallet 3", "4", null]]) });
    expect(S.adjustedTop10(f)).toEqual({ pct: 9, infraInTop10: 2 });
    expect(sevOf(S.topHoldersLabeled(f))).toBe("ok");
    expect(S.isInfraLabel("Wallet 3")).toBe(false);
  });

  it("insider PnL: warn when a top-5 wallet is up 20x", () => {
    expect(sevOf(S.insiderPnl(facts({ topHolders: holders([[null, "5", "2500"], [null, "4", "10"]]) })))).toBe("warn");
    expect(sevOf(S.insiderPnl(facts({ topHolders: holders([[null, "5", "500"]]) })))).toBe("ok");
    expect(S.insiderPnl(facts({ topHolders: holders([[null, "5", null]]) }))).toBeNull();
  });

  it("early traders exited: info when 3+ of top 5 sold out", () => {
    const tr = (bals: Array<string | null>) => ({ data: { id: "x", type: "t", attributes: { traders: bals.map((b, i) => ({ address: `T${i}`, token_balance: b, total_buy_token_amount: "100", total_sell_token_amount: b === null ? "100" : "10" })) } } });
    expect(sevOf(S.earlyTradersExited(facts({ topTraders: tr(["0", "0", "0", "5", "5"]) })))).toBe("info");
    expect(sevOf(S.earlyTradersExited(facts({ topTraders: tr(["0", "5", "5", "5", "5"]) })))).toBe("ok");
    expect(sevOf(S.earlyTradersExited(facts({ topTraders: tr([null, null, null]) })))).toBe("info");
  });

  it("large sells: warn when one sell exceeds 5% of liquidity in 24 h", () => {
    const trades = (rows: Array<[string, number, number]>) => ({ data: rows.map(([kind, usd, hAgo], i) => ({ id: `${i}`, type: "trade" as const, attributes: { kind: kind as "buy" | "sell", volume_in_usd: String(usd), tx_hash: `h${i}`, block_timestamp: new Date(NOW - hAgo * H).toISOString() } })) });
    // liquidity = max(main pool $200k, total $100k) = $200k -> threshold $10k
    expect(sevOf(S.largeSells(facts({ trades: trades([["sell", 12_000, 2]]) })))).toBe("warn");
    expect(sevOf(S.largeSells(facts({ trades: trades([["sell", 9_000, 2], ["buy", 50_000, 1]]) })))).toBe("ok");
    expect(sevOf(S.largeSells(facts({ trades: trades([["sell", 50_000, 30]]) })))).toBe("ok");
  });

  it("liquidity removed: >10% warn, >30% danger, drained pool still counted", () => {
    const ev = (rows: Array<[string, number]>) => ({ data: rows.map(([kind, usd], i) => ({ id: `${i}`, type: "liquidity_event" as const, attributes: { kind: kind as "add" | "remove", volume_in_usd: String(usd), tx_hash: `h${i}`, block_timestamp: new Date(NOW - H).toISOString() } })) });
    expect(sevOf(S.liquidityRemoved(facts({ liquidityEvents: ev([["remove", 10_000]]) })))).toBe("ok");
    expect(sevOf(S.liquidityRemoved(facts({ liquidityEvents: ev([["remove", 30_000]]) })))).toBe("warn");
    expect(sevOf(S.liquidityRemoved(facts({ liquidityEvents: ev([["remove", 100_000]]) })))).toBe("danger");
    expect(sevOf(S.liquidityRemoved(facts({ liquidityEvents: ev([["add", 100_000]]) })))).toBe("ok");
    expect(sevOf(S.liquidityRemoved(facts({ pool: { reserve_in_usd: "0" }, liquidityEvents: ev([["remove", 5_000]]) })))).toBe("danger");
  });
});

describe("combination rules", () => {
  const s = (id: string, severity: Severity) => ({ id, severity, title: id, detail: id, value: null, source: "x", headline: `${id} headline` }) as RichSignal;

  it("any danger -> DANGER", () => expect(levelOf([s("liquidity", "danger"), s("gt_score", "ok")], true)).toBe("DANGER"));
  it("two warns -> CAUTION", () => expect(levelOf([s("liquidity", "warn"), s("pool_age", "warn")], true)).toBe("CAUTION"));
  it("one warn -> NO_RED_FLAGS", () => expect(levelOf([s("liquidity", "warn"), s("gt_score", "info")], true)).toBe("NO_RED_FLAGS"));
  it("no pools -> UNKNOWN even with danger", () => expect(levelOf([s("mint_authority", "danger")], false)).toBe("UNKNOWN"));

  it("score stays inside the level band", () => {
    expect(scoreOf([s("a", "danger")], "DANGER")).toBeLessThanOrEqual(30);
    expect(scoreOf([s("a", "warn"), s("b", "warn")], "CAUTION")).toBeGreaterThanOrEqual(31);
    expect(scoreOf([s("a", "warn"), s("b", "warn")], "CAUTION")).toBeLessThanOrEqual(69);
    expect(scoreOf([], "NO_RED_FLAGS")).toBe(100);
    expect(scoreOf([], "UNKNOWN")).toBe(0);
  });

  it("headline is the heaviest signal by priority", () => {
    const sigs = [s("pool_age", "danger"), s("mint_authority", "danger"), s("liquidity", "warn")];
    expect(headlineOf(sigs, "DANGER")).toBe("mint_authority headline");
    expect(headlineOf([s("fdv_liquidity", "warn"), s("top10_share", "warn")], "CAUTION")).toBe("top10_share headline");
    expect(headlineOf([s("liquidity", "ok"), s("top10_share", "info"), s("mint_authority", "ok")], "NO_RED_FLAGS")).toBe("No red flags in 3 checks");
    expect(headlineOf([s("gt_score", "ok")], "NO_RED_FLAGS")).toBe("No red flags in 1 check");
    expect(headlineOf([], "NO_RED_FLAGS")).toBe("No red flags in the available data");
    expect(headlineOf([], "UNKNOWN")).toBe("No trading pools found for this token");
  });

  it("signals sort by severity then id", () => {
    const out = sortSignals([s("b", "ok"), s("z", "danger"), s("a", "ok"), s("c", "info"), s("y", "warn")]).map((x) => x.id);
    expect(out).toEqual(["z", "y", "c", "a", "b"]);
  });

  const coin = (categories: string[], rank: number | null = 100) => ({ id: "c", symbol: "c", name: "C", rank, categories, twitter: null, solanaMint: null });

  it("authority signals drop to info only for issuer-backed tokens (listed, verified, issuer category)", () => {
    const both = { mint_authority: "yes", freeze_authority: "yes", gt_verified: true, coingecko_coin_id: "usd-coin" };
    for (const cat of ["Stablecoins", "Liquid Staking Tokens", "Wrapped-Tokens", "Bridged-Tokens"]) {
      const issuer = computeSignals(facts({ info: both, coin: coin(["Solana Ecosystem", cat]) }), "fast");
      expect(issuer.find((x) => x.id === "mint_authority"), cat).toMatchObject({ severity: "info", why: expect.stringMatching(/stablecoins/) });
      expect(issuer.find((x) => x.id === "freeze_authority")!.severity).toBe("info");
    }
    for (const info of [{ gt_verified: true }, { coingecko_coin_id: "some-coin" }, {}]) {
      const out = computeSignals(facts({ info: { mint_authority: "yes", freeze_authority: "yes", ...info }, coin: coin(["Stablecoins"]) }), "fast");
      expect(out.find((x) => x.id === "mint_authority")!.severity, JSON.stringify(info)).toBe("danger");
      expect(out.find((x) => x.id === "freeze_authority")!.severity, JSON.stringify(info)).toBe("warn");
    }
  });

  it("an established, verified project token keeps mint authority as a warning, not explained as a stablecoin (SKR)", () => {
    const out = computeSignals(facts({ info: { mint_authority: "yes", gt_verified: true, coingecko_coin_id: "seeker" }, coin: coin(["Infrastructure", "Solana Ecosystem"], 312) }), "fast");
    const m = out.find((x) => x.id === "mint_authority")!;
    expect(m.severity).toBe("warn");
    expect(m.why).toMatch(/team/);
    expect(m.why).not.toMatch(/stablecoin|issuer/i);
  });

  it("v1.2: a listing makes a token established only with a month-old main pool or a top-1000 rank", () => {
    const listed = { coingecko_coin_id: "funny-money-2", gt_verified: true };
    const young = { pool_created_at: new Date(NOW - 8 * 24 * H).toISOString() };
    expect(S.isEstablished(facts({ info: listed, pool: young }))).toBe(false);
    expect(S.isEstablished(facts({ info: listed, pool: young, coin: coin([], 3640) }))).toBe(false);
    expect(S.isEstablished(facts({ info: listed, pool: young, coin: coin([], 312) }))).toBe(true);
    expect(S.isEstablished(facts({ info: listed }))).toBe(true); // default pool: 30 days old
    expect(S.needsCoin(facts({ info: listed, pool: young }))).toBe(true);
    expect(S.needsCoin(facts({ info: listed }))).toBe(false);
    expect(S.needsCoin(facts({ info: { ...listed, mint_authority: "yes" } }))).toBe(true);
  });

  it("established tokens: concentration and FDV/liquidity become info with a why; scam patterns are never capped", () => {
    const established = [
      { info: { gt_verified: true } },
      { info: { coingecko_coin_id: "x" } },
      // contract v1.1: main pool older than 180 days with at least $1M
      { pool: { pool_created_at: new Date(NOW - 200 * 24 * H).toISOString(), reserve_in_usd: "1500000" } },
    ];
    for (const o of established) {
      const f = facts({
        ...o,
        token: { fdv_usd: "900000000" },
        info: { ...o.info, is_honeypot: "yes", developer_holding_percentage: "30", holders: { distribution_percentage: { top_10: "80" } } },
      });
      const out = computeSignals(f, "fast");
      const by = (id: string) => out.find((x) => x.id === id)!;
      expect(by("top10_share"), JSON.stringify(o)).toMatchObject({ severity: "info", why: expect.stringMatching(/exchanges, treasuries/) });
      expect(by("fdv_liquidity")).toMatchObject({ severity: "info", why: expect.stringMatching(/centralized exchanges/) });
      expect(by("honeypot").severity).toBe("danger");
      expect(by("dev_share").severity).toBe("danger");
    }
    // Old but shallow, or deep but young: not established.
    for (const pool of [
      { pool_created_at: new Date(NOW - 200 * 24 * H).toISOString(), reserve_in_usd: "900000" },
      { pool_created_at: new Date(NOW - 100 * 24 * H).toISOString(), reserve_in_usd: "5000000" },
    ]) {
      const out = computeSignals(facts({ pool, info: { holders: { distribution_percentage: { top_10: "80" } } } }), "fast");
      expect(out.find((x) => x.id === "top10_share")!.severity).toBe("danger");
    }
  });

  it("established token with liquidity spread over many pools: graded on the total, exit cost capped at warn", () => {
    // Main pool $7k (SOL side $3.3k), $117k across all pools: like DRIFT, whose real $1,000 sell cost ~6.7% on Jupiter.
    const thin = { reserve_in_usd: "7000", base_token_liquidity_usd: "3700", quote_token_liquidity_usd: "3300" };
    const listed = computeSignals(facts({ pool: thin, token: { total_reserve_in_usd: "117000" }, info: { coingecko_coin_id: "drift-protocol" } }), "fast");
    expect(listed.find((x) => x.id === "liquidity")).toMatchObject({ severity: "ok", detail: expect.stringMatching(/\$117k in total/) });
    expect(listed.find((x) => x.id === "exit_cost")).toMatchObject({ severity: "warn", why: expect.stringMatching(/upper bound/) });
    // Unlisted: the total may include fake-reserve pools, so the main pool decides.
    const unlisted = computeSignals(facts({ pool: thin, token: { total_reserve_in_usd: "117000" } }), "fast");
    expect(unlisted.find((x) => x.id === "liquidity")!.severity).toBe("danger");
    expect(unlisted.find((x) => x.id === "exit_cost")!.severity).toBe("danger");
    // Listed but the main pool is nearly all of it: no excuse, still danger.
    const single = computeSignals(facts({ pool: thin, token: { total_reserve_in_usd: "9000" }, info: { coingecko_coin_id: "x" } }), "fast");
    expect(single.find((x) => x.id === "liquidity")!.severity).toBe("danger");
    expect(single.find((x) => x.id === "exit_cost")!.severity).toBe("danger");
  });

  it("every signal carries a why without forbidden words", () => {
    const f = facts({ info: { mint_authority: "yes", launchpad_details: { completed: false, graduation_percentage: 10 } }, pool: { transactions: { h1: { buys: 5, sells: 30 }, h24: { buys: 1000, buyers: 10 } } } });
    const out = computeSignals(f, "full");
    expect(out.length).toBeGreaterThan(8);
    for (const x of out) {
      expect(x.why, x.id).toMatch(/\w/);
      expect(x.why, x.id).not.toMatch(/\b(safe|guarantee)/i);
    }
    for (const w of Object.values(S.WHY)) expect(w).not.toMatch(/\b(safe|guarantee)/i);
  });

  it("a throwing signal costs one signal, not the verdict", () => {
    const f = facts();
    (f.info as any).holders = { get distribution_percentage() { throw new Error("boom"); } };
    const out = computeSignals(f, "fast");
    expect(out.find((x) => x.id === "top10_share")).toBeUndefined();
    expect(out.find((x) => x.id === "liquidity")).toBeDefined();
  });

  it("token without pools -> UNKNOWN with the 'No pools' signal and 30 s TTL", () => {
    const v = buildVerdict({ facts: facts({ noPools: true }), depth: "fast", resolvedFrom: "token", asOf: "2026-12-08T20:45:00Z" });
    expect(v.verdict.level).toBe("UNKNOWN");
    expect(v.market.mainPool).toBeNull();
    expect(v.cacheTtlSec).toBe(30);
    expect(v.signals.find((x) => x.id === "liquidity")).toMatchObject({ severity: "info", title: "No pools" });
  });
});

describe("main pool selection on real data", () => {
  it("USDC's fake-reserve pools are all anomalous", () => {
    const t = fixture("usdc", "token");
    const pools = t.included.filter((p: any) => p.type === "pool").map((p: any) => poolView(p, MINTS.usdc));
    expect(pools.every((p: any) => p.anomalous)).toBe(true);
    expect(mainPoolOf(pools)).toBeNull();
  });

  it("bonding-curve pools are never anomalous even though lopsided", () => {
    const t = fixture("pump_fresh", "token");
    const p = poolView(t.included[0], MINTS.pump_fresh);
    expect(p.dex).toBe("pump-fun");
    expect(p.anomalous).toBe(false);
  });

  it("picks the deepest pool, not the first listed", () => {
    const t = fixture("bonk", "token");
    const pools = t.included.filter((p: any) => p.type === "pool").map((p: any) => poolView(p, MINTS.bonk));
    expect(mainPoolOf(pools)!.dex).toBe("meteora");
  });
});

describe("v1.1 young tokens", () => {
  const s = (id: string, severity: Severity) => ({ id, severity, title: id, detail: id, value: null, source: "x", headline: `${id} headline` }) as RichSignal;
  const young = facts({ pool: { pool_created_at: new Date(NOW - 10 * H).toISOString() } });

  it("a young pool of a not-established token is never NO_RED_FLAGS", () => {
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "warn"), s("gt_score", "ok")], young)).toBe("CAUTION");
  });
  it("an old pool keeps NO_RED_FLAGS", () => {
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "ok")], young)).toBe("NO_RED_FLAGS");
  });
  it("established tokens keep NO_RED_FLAGS; a listing alone no longer makes a 10-hour-old token established", () => {
    const young10h = { pool_created_at: new Date(NOW - 10 * H).toISOString() };
    const ranked = facts({ info: { coingecko_coin_id: "x", gt_verified: true }, pool: young10h, coin: { id: "x", symbol: "x", name: "X", rank: 42, categories: [], twitter: null, solanaMint: null } });
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "warn")], ranked)).toBe("NO_RED_FLAGS");
    const listedOnly = facts({ info: { coingecko_coin_id: "x", gt_verified: true }, pool: young10h });
    expect(youngPoolFloor("NO_RED_FLAGS", [s("pool_age", "warn")], listedOnly)).toBe("CAUTION");
  });
  it("never lowers DANGER", () => {
    expect(youngPoolFloor("DANGER", [s("pool_age", "warn")], young)).toBe("DANGER");
  });

  it("price spike: warns from +300% in 24h on not-established tokens", () => {
    const spike = (h24: string, info: Partial<InfoAttrs> | null = null) =>
      sevOf(S.priceSpike(facts({ info, pool: { price_change_percentage: { m5: "0", h1: "0", h6: "0", h24 } as any } })));
    expect(spike("2359.68")).toBe("warn");
    expect(spike("299")).toBeNull();
    expect(spike("-80")).toBeNull();
    expect(spike("2359.68", { coingecko_coin_id: "x", gt_verified: true })).toBeNull();
  });
  it("price spike carries a why", () => {
    const sig = S.priceSpike(facts({ pool: { price_change_percentage: { m5: "0", h1: "0", h6: "0", h24: "500" } as any } }));
    expect(sig?.title).toBe("Price spike");
    expect(S.WHY.price_spike).toMatch(/late buyers/);
  });
});
