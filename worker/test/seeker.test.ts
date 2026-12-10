import { describe, expect, it } from "vitest";
import type { SgtChecker } from "../src/services";
import { SKR_MINT } from "../src/solana/seeker";
import { shapeErrors } from "./contract";
import { harness, MINTS, TEST_RPC, WALLET } from "./helpers";

/** A Genesis Token mint (any valid address does for the fake checker). */
const SGT = "GT2zuHVaZQYZSyQMgJPLzvkmyztfyXg2NJunqFp4p3A4";
/** SKR price in the recorded CoinGecko token fixture (test/fixtures/cg/lists/tokens/SKR…/token.json). */
const SKR_PRICE = 0.008598513321;

/** A jsonParsed token account as getTokenAccountsByOwner returns it. */
function account(mint: string, amount: string, decimals = 6, program = "spl-token") {
  return {
    pubkey: "Acc1111111111111111111111111111111111111111",
    account: {
      data: { parsed: { info: { mint, owner: WALLET, tokenAmount: { amount, decimals, uiAmountString: "" } }, type: "account" }, program, space: 165 },
      executable: false,
      lamports: 2039280,
      owner: "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA",
    },
  };
}

function seekerHarness(o: { accounts?: unknown[]; sgt?: SgtChecker | null; rpcUrl?: string } = {}) {
  const sgtCalls: string[] = [];
  const sgt: SgtChecker | null =
    o.sgt === undefined ? async (w) => (sgtCalls.push(w), w === WALLET ? SGT : null) : o.sgt;
  const h = harness({ overrides: { sgt }, env: o.rpcUrl ? { SOLANA_RPC_URL: o.rpcUrl } : {} });
  // Balance by mint filter (any wallet); .skr names come from the recordings.
  h.rpc.answer = (method, params) =>
    method === "getTokenAccountsByOwner" && params?.[1]?.mint === SKR_MINT ? { context: { slot: 1 }, value: o.accounts ?? [] } : undefined;
  return { ...h, sgtCalls };
}

async function getJson(h: ReturnType<typeof harness>, path: string) {
  const r = await h.get(path);
  return { status: r.status, body: (await r.json()) as any };
}

const balanceCalls = (h: ReturnType<typeof harness>) => h.rpc.calls.filter((c) => c.method === "getTokenAccountsByOwner");

describe("GET /v1/seeker/{wallet}", () => {
  it("Genesis holder with SKR in two accounts and a .skr name", async () => {
    const h = seekerHarness({ accounts: [account(SKR_MINT, "1234567890"), account(SKR_MINT, "1000000")] });
    const { status, body } = await getJson(h, `/v1/seeker/${WALLET}`);
    expect(status).toBe(200);
    expect(shapeErrors("seeker", body)).toEqual([]);
    expect(body).toEqual({
      wallet: WALLET,
      genesis: { holder: true, mint: SGT },
      skr: { amountUi: "1235.56789", amountRaw: "1235567890", valueUsd: (1235.56789 * SKR_PRICE).toFixed(2) },
      skrName: "beeman.skr",
      attribution: { text: "Data provided by CoinGecko", url: "https://www.coingecko.com" },
    });
    expect(body.skr.valueUsd).toBe("10.62");
    // One balance call, filtered by the SKR mint (covers either token program), jsonParsed.
    expect(balanceCalls(h).map((c) => c.params)).toEqual([[WALLET, { mint: SKR_MINT }, { encoding: "jsonParsed", commitment: "confirmed" }]]);
    expect(h.sgtCalls).toEqual([WALLET]);
    // Priced with one CoinGecko token call.
    expect(h.cg.calls).toHaveLength(1);
    expect(h.cg.calls[0]).toContain(`/tokens/${SKR_MINT}?`);
  });

  it("wallet without SKR or a Genesis Token: skr null, holder false, no CoinGecko call", async () => {
    const h = seekerHarness({ accounts: [account(SKR_MINT, "0")] });
    const { status, body } = await getJson(h, `/v1/seeker/${MINTS.missing}`);
    expect(status).toBe(200);
    expect(shapeErrors("seeker", body)).toEqual([]);
    expect(body).toMatchObject({ wallet: MINTS.missing, genesis: { holder: false, mint: null }, skr: null, skrName: null });
    expect(h.cg.calls).toEqual([]);
  });

  it("ignores accounts of other mints", async () => {
    const h = seekerHarness({ accounts: [account(MINTS.bonk, "5000")] });
    expect((await getJson(h, `/v1/seeker/${WALLET}`)).body.skr).toBeNull();
  });

  it("is cached for 10 minutes per wallet; the SKR price is shared between wallets", async () => {
    const h = seekerHarness({ accounts: [account(SKR_MINT, "2000000")] });
    await getJson(h, `/v1/seeker/${WALLET}`);
    // Another wallet: its own balance, the cached price.
    await getJson(h, `/v1/seeker/${MINTS.missing}`);
    expect(balanceCalls(h)).toHaveLength(2);
    expect(h.cg.calls).toHaveLength(1);
    h.clock.now += 9 * 60_000;
    expect((await getJson(h, `/v1/seeker/${WALLET}`)).status).toBe(200);
    expect(balanceCalls(h)).toHaveLength(2);
    expect(h.sgtCalls).toHaveLength(2);
    h.clock.now += 2 * 60_000;
    await getJson(h, `/v1/seeker/${WALLET}`);
    expect(balanceCalls(h)).toHaveLength(3);
    expect(h.sgtCalls).toHaveLength(3);
  });

  it("CoinGecko down: valueUsd null, cached only briefly", async () => {
    const h = seekerHarness({ accounts: [account(SKR_MINT, "2000000")] });
    h.cg.fail.token = 500;
    const { status, body } = await getJson(h, `/v1/seeker/${WALLET}`);
    expect(status).toBe(200);
    expect(body.skr).toEqual({ amountUi: "2", amountRaw: "2000000", valueUsd: null });
    delete h.cg.fail.token;
    h.clock.now += 31_000;
    expect((await getJson(h, `/v1/seeker/${WALLET}`)).body.skr.valueUsd).toBe((2 * SKR_PRICE).toFixed(2));
  });

  it("name lookup failing costs only the name", async () => {
    const h = seekerHarness({ accounts: [account(SKR_MINT, "2000000")] });
    h.rpc.fail.getAccountInfo = 500;
    const { status, body } = await getJson(h, `/v1/seeker/${WALLET}`);
    expect(status).toBe(200);
    expect(body).toMatchObject({ genesis: { holder: true }, skrName: null, skr: { amountUi: "2" } });
  });

  it("reuses a cached /v1/name answer", async () => {
    const h = seekerHarness();
    await getJson(h, `/v1/name/${WALLET}`);
    const n = h.rpc.calls.filter((c) => c.method === "getAccountInfo").length;
    expect((await getJson(h, `/v1/seeker/${WALLET}`)).body.skrName).toBe("beeman.skr");
    expect(h.rpc.calls.filter((c) => c.method === "getAccountInfo")).toHaveLength(n);
  });

  it("Genesis Token check failing -> 502 UPSTREAM, nothing cached", async () => {
    let fail = true;
    const h = seekerHarness({
      sgt: async () => {
        if (fail) throw new Error(`fetch failed: ${TEST_RPC}`);
        return null;
      },
      rpcUrl: TEST_RPC,
    });
    const r = await getJson(h, `/v1/seeker/${WALLET}`);
    expect(r.status).toBe(502);
    expect(r.body.error.code).toBe("UPSTREAM");
    expect(JSON.stringify(r.body)).not.toContain("secret-test-key");
    fail = false;
    expect((await getJson(h, `/v1/seeker/${WALLET}`)).status).toBe(200);
  });

  it("balance RPC failing -> 502 UPSTREAM without the RPC URL", async () => {
    const h = seekerHarness({ rpcUrl: TEST_RPC });
    h.rpc.fail.getTokenAccountsByOwner = 500;
    const r = await getJson(h, `/v1/seeker/${WALLET}`);
    expect(r.status).toBe(502);
    expect(r.body.error.code).toBe("UPSTREAM");
    expect(JSON.stringify(r.body)).not.toContain("secret-test-key");
  });

  it("Genesis Token check not configured (no SOLANA_RPC_URL): holder false", async () => {
    const h = seekerHarness({ sgt: null });
    expect((await getJson(h, `/v1/seeker/${WALLET}`)).body.genesis).toEqual({ holder: false, mint: null });
  });

  it.each([
    ["abc"],
    ["0OIl0OIl0OIl0OIl0OIl0OIl0OIl0OIl0OIl"], // not base58
    ["1111111111111111111111111111111111111111111"], // base58, decodes to 43 zero bytes
    ["zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"], // base58, more than 32 bytes
  ])("bad wallet %s -> 400 BAD_REQUEST, no RPC", async (w) => {
    const h = seekerHarness();
    const { status, body } = await getJson(h, `/v1/seeker/${w}`);
    expect(status).toBe(400);
    expect(body.error.code).toBe("BAD_REQUEST");
    expect(h.rpc.calls).toEqual([]);
    expect(h.sgtCalls).toEqual([]);
  });
});
