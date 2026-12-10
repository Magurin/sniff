import { describe, expect, it } from "vitest";
import { decodeBase58 } from "../src/lib/base58";
import { feePayerOf, requiredSignersOf } from "../src/jupiter/orders";
import { MAX_BUY_SKR_RAW, toUi } from "../src/routes/swap";
import { SKR_MINT } from "../src/solana/seeker";
import { harness, MINTS } from "./helpers";

const TAKER = "7xKXtg2CW87d97TXJSDpbD5jBkheTqA83TZRuJosgAsU";

function jupiter(handler: (url: URL, init?: RequestInit) => { status?: number; body: unknown }) {
  const calls: Array<{ url: URL; init?: RequestInit }> = [];
  const fetchFn = (async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = new URL(String(input instanceof Request ? input.url : input));
    calls.push({ url, init });
    const { status = 200, body } = handler(url, init);
    return new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
  }) as typeof fetch;
  return { fetchFn, calls };
}

const ORDER_OK = {
  mode: "ultra",
  inputMint: "So11111111111111111111111111111111111111112",
  outputMint: MINTS.bonk,
  inAmount: "10000000",
  outAmount: "98765432100",
  otherAmountThreshold: "98271604939",
  slippageBps: 50,
  priceImpact: -0.0123,
  feeBps: 10,
  router: "metis",
  transaction: "AQAAAA==",
  lastValidBlockHeight: "312345678",
  requestId: "req-1",
};

describe("GET /v1/swap/order", () => {
  it("proxies Jupiter /order with wSOL input and maps the response", async () => {
    const j = jupiter(() => ({ body: ORDER_OK }));
    const h = harness({ jupiter: j.fetchFn, env: { JUPITER_API_KEY: "jk-test" } });
    const r = await h.get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=10000000&taker=${TAKER}`);
    expect(r.status).toBe(200);
    expect(await r.json()).toEqual({
      requestId: expect.stringMatching(/^req-1\.\d+\.[\w-]{22}$/),
      transaction: "AQAAAA==",
      lastValidBlockHeight: "312345678",
      inLamports: "10000000",
      outAmount: "98765432100",
      outAmountUi: "987654.321", // BONK has 5 decimals (from CoinGecko token data)
      priceImpactPct: "0.0123",
      feeBps: 10,
      router: "metis",
      inputMint: "So11111111111111111111111111111111111111112",
      outputMint: MINTS.bonk,
      inAmount: "10000000",
      minOutAmount: "98271604939",
      minOutAmountUi: "982716.04939",
      slippageBps: 50,
    });
    const call = j.calls[0]!;
    expect(call.url.origin + call.url.pathname).toBe("https://api.jup.ag/swap/v2/order");
    expect(Object.fromEntries(call.url.searchParams)).toEqual({ inputMint: "So11111111111111111111111111111111111111112", outputMint: MINTS.bonk, amount: "10000000", taker: TAKER });
    expect((call.init?.headers as Record<string, string>)["x-api-key"]).toBe("jk-test");
  });

  it("sends no x-api-key when JUPITER_API_KEY is unset", async () => {
    const j = jupiter(() => ({ body: ORDER_OK }));
    await harness({ jupiter: j.fetchFn }).get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=1000&taker=${TAKER}`);
    expect((j.calls[0]!.init?.headers as Record<string, string>)["x-api-key"]).toBeUndefined();
  });

  it.each([
    [1, "metis", 409, "INSUFFICIENT_SOL"],
    [2, "metis", 409, "INSUFFICIENT_SOL"],
    [1, "jupiterz", 409, "INSUFFICIENT_SOL"],
    [2, "jupiterz", 502, "UPSTREAM"], // JupiterZ code 2 = missing token account, not SOL
    [3, "metis", 502, "UPSTREAM"],
  ])("errorCode %s from %s -> %s %s", async (code, router, status, err) => {
    const j = jupiter(() => ({ body: { ...ORDER_OK, transaction: "", router, errorCode: code, errorMessage: "Insufficient funds" } }));
    const r = await harness({ jupiter: j.fetchFn }).get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=1000&taker=${TAKER}`);
    expect(r.status).toBe(status);
    expect(((await r.json()) as any).error.code).toBe(err);
  });

  it("Jupiter 5xx -> 502 UPSTREAM, 400 -> 400 BAD_REQUEST", async () => {
    const down = jupiter(() => ({ status: 503, body: { error: "unavailable" } }));
    expect((await harness({ jupiter: down.fetchFn }).get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=1000&taker=${TAKER}`)).status).toBe(502);
    const bad = jupiter(() => ({ status: 400, body: { error: "Invalid outputMint" } }));
    expect((await harness({ jupiter: bad.fetchFn }).get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=1000&taker=${TAKER}`)).status).toBe(400);
  });

  it.each([
    ["mint=x&lamports=1000&taker=" + TAKER],
    [`mint=${MINTS.bonk}&lamports=0&taker=${TAKER}`],
    [`mint=${MINTS.bonk}&lamports=1.5&taker=${TAKER}`],
    [`mint=${MINTS.bonk}&lamports=1000`],
  ])("bad params %s -> 400", async (qs) => {
    const r = await harness({ jupiter: jupiter(() => ({ body: ORDER_OK })).fetchFn }).get(`/v1/swap/order?${qs}`);
    expect(r.status).toBe(400);
  });
});

describe("GET /v1/swap/order v1.1 fields", () => {
  it("missing otherAmountThreshold/slippageBps -> null, never invented", async () => {
    const { otherAmountThreshold: _o, slippageBps: _s, inputMint: _i, outputMint: _m, ...bare } = ORDER_OK;
    const j = jupiter(() => ({ body: bare }));
    const body = (await (await harness({ jupiter: j.fetchFn }).get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=10000000&taker=${TAKER}`)).json()) as any;
    expect(body).toMatchObject({ inputMint: "So11111111111111111111111111111111111111112", outputMint: MINTS.bonk, inAmount: "10000000", minOutAmount: null, minOutAmountUi: null, slippageBps: null });
  });
});

describe("GET /v1/swap/order paid with SKR (v1.3)", () => {
  const WSOL = "So11111111111111111111111111111111111111112";
  const SKR_ORDER = { ...ORDER_OK, inputMint: SKR_MINT, inAmount: "2500000000", requestId: "req-skr" };
  const url = (qs: string) => `/v1/swap/order?mint=${MINTS.bonk}&taker=${TAKER}&${qs}`;

  it("sends SKR as Jupiter's inputMint with the raw amount; same response shape, inLamports 0", async () => {
    const j = jupiter(() => ({ body: SKR_ORDER }));
    const r = await harness({ jupiter: j.fetchFn }).get(url(`inputMint=${SKR_MINT}&amount=2500000000`));
    expect(r.status).toBe(200);
    expect(await r.json()).toEqual({
      requestId: expect.stringMatching(/^req-skr\.\d+\.[\w-]{22}$/),
      transaction: "AQAAAA==",
      lastValidBlockHeight: "312345678",
      inLamports: "0",
      outAmount: "98765432100",
      outAmountUi: "987654.321",
      priceImpactPct: "0.0123",
      feeBps: 10,
      router: "metis",
      inputMint: SKR_MINT,
      outputMint: MINTS.bonk,
      inAmount: "2500000000",
      minOutAmount: "98271604939",
      minOutAmountUi: "982716.04939",
      slippageBps: 50,
    });
    expect(Object.fromEntries(j.calls[0]!.url.searchParams)).toEqual({ inputMint: SKR_MINT, outputMint: MINTS.bonk, amount: "2500000000", taker: TAKER });
  });

  it("explicit wSOL inputMint is the default SOL order", async () => {
    const j = jupiter(() => ({ body: ORDER_OK }));
    const r = await harness({ jupiter: j.fetchFn }).get(url(`inputMint=${WSOL}&lamports=10000000`));
    expect(r.status).toBe(200);
    expect(((await r.json()) as any).inLamports).toBe("10000000");
    expect(j.calls[0]!.url.searchParams.get("inputMint")).toBe(WSOL);
  });

  it("an SKR order executes only for the wallet it was built for", async () => {
    const j = jupiter((u) => (u.pathname.endsWith("/order") ? { body: SKR_ORDER } : { body: { status: "Success", signature: "5sig" } }));
    const h = harness({ jupiter: j.fetchFn });
    const { requestId } = (await (await h.get(url(`inputMint=${SKR_MINT}&amount=2500000000`))).json()) as any;
    expect((await h.post("/v1/swap/execute", { requestId, signedTransaction: signedTx(MINTS.jup) })).status).toBe(400);
    const ok = await h.post("/v1/swap/execute", { requestId, signedTransaction: signedTx(TAKER) });
    expect(ok.status).toBe(200);
    const exec = j.calls.find((c) => c.url.pathname.endsWith("/execute"))!;
    expect(JSON.parse(String(exec.init?.body)).requestId).toBe("req-skr");
  });

  it("caps an SKR buy at 1,000,000 SKR", async () => {
    const h = harness({ jupiter: jupiter(() => ({ body: SKR_ORDER })).fetchFn });
    expect(MAX_BUY_SKR_RAW).toBe(1_000_000_000_000n);
    expect((await h.get(url(`inputMint=${SKR_MINT}&amount=${MAX_BUY_SKR_RAW}`))).status).toBe(200);
    const r = await h.get(url(`inputMint=${SKR_MINT}&amount=${MAX_BUY_SKR_RAW + 1n}`));
    expect(r.status).toBe(400);
    expect(((await r.json()) as any).error.message).toMatch(/1,000,000 SKR/);
  });

  it.each([
    [`inputMint=${MINTS.usdc}&amount=1000`], // only wSOL or SKR
    [`inputMint=${MINTS.usdc}&lamports=1000`],
    [`inputMint=SKR&amount=1000`], // the mint, not a symbol
    [`inputMint=${SKR_MINT}`], // amount missing
    [`inputMint=${SKR_MINT}&amount=0`],
    [`inputMint=${SKR_MINT}&amount=1.5`],
    [`inputMint=${SKR_MINT}&lamports=1000`], // lamports do not apply to SKR
    [`inputMint=${SKR_MINT}&amount=1000&lamports=1000`],
  ])("bad params %s -> 400, Jupiter not called", async (qs) => {
    const j = jupiter(() => ({ body: SKR_ORDER }));
    const r = await harness({ jupiter: j.fetchFn }).get(url(qs));
    expect(r.status).toBe(400);
    expect(((await r.json()) as any).error.code).toBe("BAD_REQUEST");
    expect(j.calls).toEqual([]);
  });

  it("buying SKR with SKR -> 400", async () => {
    const r = await harness({ jupiter: jupiter(() => ({ body: SKR_ORDER })).fetchFn }).get(`/v1/swap/order?mint=${SKR_MINT}&taker=${TAKER}&inputMint=${SKR_MINT}&amount=1000`);
    expect(r.status).toBe(400);
  });

  it.each([
    [1, "metis", 409, "INSUFFICIENT_SOL", /Not enough SKR/],
    [1, "jupiterz", 409, "INSUFFICIENT_SOL", /Not enough SKR/],
    [2, "metis", 409, "INSUFFICIENT_SOL", /SOL to pay network fees/],
    [2, "jupiterz", 502, "UPSTREAM", /code 2/],
  ])("errorCode %s from %s -> %s %s", async (code, router, status, err, msg) => {
    const j = jupiter(() => ({ body: { ...SKR_ORDER, transaction: "", router, errorCode: code, errorMessage: "Insufficient balance" } }));
    const r = await harness({ jupiter: j.fetchFn }).get(url(`inputMint=${SKR_MINT}&amount=1000`));
    expect(r.status).toBe(status);
    const e = ((await r.json()) as any).error;
    expect(e.code).toBe(err);
    expect(e.message).toMatch(msg);
  });
});

describe("GET /v1/swap/sell", () => {
  const SELL_OK = {
    mode: "ultra",
    inputMint: MINTS.bonk,
    outputMint: "So11111111111111111111111111111111111111112",
    inAmount: "98765432100",
    outAmount: "9876543",
    otherAmountThreshold: "9827160",
    slippageBps: 50,
    priceImpact: -0.02,
    feeBps: 10,
    router: "metis",
    transaction: "AQAAAA==",
    lastValidBlockHeight: 312345679,
    requestId: "req-sell",
  };

  it("proxies Jupiter /order with wSOL output and reports SOL amounts", async () => {
    const j = jupiter(() => ({ body: SELL_OK }));
    const h = harness({ jupiter: j.fetchFn });
    const r = await h.get(`/v1/swap/sell?mint=${MINTS.bonk}&amount=98765432100&taker=${TAKER}`);
    expect(r.status).toBe(200);
    expect(await r.json()).toEqual({
      requestId: expect.stringMatching(/^req-sell\.\d+\.[\w-]{22}$/),
      transaction: "AQAAAA==",
      lastValidBlockHeight: "312345679",
      inLamports: "0",
      outAmount: "9876543",
      outAmountUi: "0.009876543",
      priceImpactPct: "0.02",
      feeBps: 10,
      router: "metis",
      inputMint: MINTS.bonk,
      outputMint: "So11111111111111111111111111111111111111112",
      inAmount: "98765432100",
      minOutAmount: "9827160",
      minOutAmountUi: "0.00982716",
      slippageBps: 50,
    });
    expect(Object.fromEntries(j.calls[0]!.url.searchParams)).toEqual({ inputMint: MINTS.bonk, outputMint: "So11111111111111111111111111111111111111112", amount: "98765432100", taker: TAKER });
    // Output is SOL: no CoinGecko decimals lookup needed.
    expect(h.cg.calls).toEqual([]);
  });

  it.each([
    [1, "metis", 409, "INSUFFICIENT_SOL", /token/],
    [2, "metis", 409, "INSUFFICIENT_SOL", /SOL to pay network fees/],
    [1, "jupiterz", 409, "INSUFFICIENT_SOL", /token/],
    [2, "jupiterz", 502, "UPSTREAM", /code 2/],
    [3, "metis", 502, "UPSTREAM", /code 3/],
  ])("errorCode %s from %s -> %s %s", async (code, router, status, err, msg) => {
    const j = jupiter(() => ({ body: { ...SELL_OK, transaction: "", router, errorCode: code, errorMessage: "Insufficient funds" } }));
    const r = await harness({ jupiter: j.fetchFn }).get(`/v1/swap/sell?mint=${MINTS.bonk}&amount=1000&taker=${TAKER}`);
    expect(r.status).toBe(status);
    const e = ((await r.json()) as any).error;
    expect(e.code).toBe(err);
    expect(e.message).toMatch(msg);
  });

  it.each([
    [`mint=x&amount=1000&taker=${TAKER}`],
    [`mint=${MINTS.bonk}&amount=0&taker=${TAKER}`],
    [`mint=${MINTS.bonk}&amount=1.5&taker=${TAKER}`],
    [`mint=${MINTS.bonk}&amount=18446744073709551616&taker=${TAKER}`],
    [`mint=So11111111111111111111111111111111111111112&amount=1000&taker=${TAKER}`],
    [`mint=${MINTS.bonk}&amount=1000`],
  ])("bad params %s -> 400", async (qs) => {
    const r = await harness({ jupiter: jupiter(() => ({ body: SELL_OK })).fetchFn }).get(`/v1/swap/sell?${qs}`);
    expect(r.status).toBe(400);
    expect(((await r.json()) as any).error.code).toBe("BAD_REQUEST");
  });

  it("accepts the u64 maximum", async () => {
    const j = jupiter(() => ({ body: SELL_OK }));
    const r = await harness({ jupiter: j.fetchFn }).get(`/v1/swap/sell?mint=${MINTS.bonk}&amount=18446744073709551615&taker=${TAKER}`);
    expect(r.status).toBe(200);
  });
});

/** A minimal v0 transaction (one signature) whose fee payer is `payer`. */
function signedTx(payer: string): string {
  const pk = decodeBase58(payer)!;
  const bytes = [1, ...new Array<number>(64).fill(7), 0x80, 1, 0, 1, 2, ...pk, ...new Array<number>(32).fill(9), ...new Array<number>(32).fill(1), 0, 0];
  return btoa(String.fromCharCode(...bytes));
}

/**
 * A v0 transaction with `signers.length` required signatures (fee payer first), as gasless and Jupiter Z (RFQ)
 * orders are built: Jupiter or the market maker pays the fee, the taker signs second.
 */
function multiSignerTx(signers: string[], extraKeys = 2): string {
  const keys = signers.flatMap((k) => [...decodeBase58(k)!]);
  const others = new Array<number>(32 * extraKeys).fill(5);
  const n = signers.length;
  const bytes = [n, ...new Array<number>(64 * n).fill(7), 0x80, n, 0, 1, n + extraKeys, ...keys, ...others, ...new Array<number>(32).fill(1), 0, 0];
  return btoa(String.fromCharCode(...bytes));
}

/** Jupiter fake answering /order with ORDER_OK and /execute with `execute`. */
function jupiterWithExecute(execute: { status?: number; body: unknown }) {
  return jupiter((url) => (url.pathname.endsWith("/order") ? { body: ORDER_OK } : execute));
}

async function orderFor(h: ReturnType<typeof harness>, taker = TAKER): Promise<string> {
  const r = await h.get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=10000000&taker=${taker}`);
  expect(r.status).toBe(200);
  return ((await r.json()) as any).requestId;
}

describe("POST /v1/swap/execute", () => {
  it("returns signature on Success and sends Jupiter its own requestId", async () => {
    const j = jupiterWithExecute({ body: { status: "Success", signature: "5sig", code: 0, totalOutputAmount: "98765432100" } });
    const h = harness({ jupiter: j.fetchFn });
    const requestId = await orderFor(h);
    const tx = signedTx(TAKER);
    const r = await h.post("/v1/swap/execute", { requestId, signedTransaction: tx });
    expect(r.status).toBe(200);
    expect(await r.json()).toEqual({ status: "Success", signature: "5sig", outAmount: "98765432100" });
    const exec = j.calls.find((c) => c.url.pathname.endsWith("/execute"))!;
    expect(exec.url.pathname).toBe("/swap/v2/execute");
    expect(JSON.parse(String(exec.init?.body))).toEqual({ signedTransaction: tx, requestId: "req-1" });
  });

  it("Failed -> 502 SWAP_FAILED with Jupiter's error", async () => {
    const j = jupiterWithExecute({ body: { status: "Failed", signature: "5sig", error: "Transaction expired", code: -1005 } });
    const h = harness({ jupiter: j.fetchFn });
    const r = await h.post("/v1/swap/execute", { requestId: await orderFor(h), signedTransaction: signedTx(TAKER) });
    expect(r.status).toBe(502);
    expect(((await r.json()) as any).error).toEqual({ code: "SWAP_FAILED", message: "Transaction expired (code -1005)" });
  });

  it("Jupiter 400 (invalid signed tx) -> SWAP_FAILED", async () => {
    const j = jupiterWithExecute({ status: 400, body: { error: "Invalid signed transaction", code: -2 } });
    const h = harness({ jupiter: j.fetchFn });
    const r = await h.post("/v1/swap/execute", { requestId: await orderFor(h), signedTransaction: signedTx(TAKER) });
    expect(((await r.json()) as any).error.code).toBe("SWAP_FAILED");
  });

  it("rejects orders it did not issue, expired ones and other takers, without calling Jupiter", async () => {
    const j = jupiterWithExecute({ body: { status: "Success", signature: "5sig" } });
    const h = harness({ jupiter: j.fetchFn });
    const requestId = await orderFor(h);
    const expectRejected = async (body: unknown) => {
      const r = await h.post("/v1/swap/execute", body);
      expect(r.status).toBe(400);
      expect(((await r.json()) as any).error).toEqual({ code: "BAD_REQUEST", message: "Unknown or expired order." });
    };
    await expectRejected({ requestId: "req-1", signedTransaction: signedTx(TAKER) });
    await expectRejected({ requestId: requestId.replace(/.$/, (ch) => (ch === "A" ? "B" : "A")), signedTransaction: signedTx(TAKER) });
    await expectRejected({ requestId, signedTransaction: signedTx(MINTS.jup) });
    h.clock.now += 181_000;
    await expectRejected({ requestId, signedTransaction: signedTx(TAKER) });
    expect(j.calls.filter((c) => c.url.pathname.endsWith("/execute"))).toEqual([]);
  });

  it("accepts gasless / RFQ orders whose fee payer is not the taker, when the taker is a required signer", async () => {
    const j = jupiterWithExecute({ body: { status: "Success", signature: "5sig", totalOutputAmount: "1" } });
    const h = harness({ jupiter: j.fetchFn });
    const requestId = await orderFor(h);
    const MAKER = MINTS.jup;
    const tx = multiSignerTx([MAKER, TAKER]);
    expect(requiredSignersOf(tx)).toEqual([MAKER, TAKER]);
    expect(feePayerOf(tx)).toBe(MAKER);
    const r = await h.post("/v1/swap/execute", { requestId, signedTransaction: tx });
    expect(r.status).toBe(200);
    expect(JSON.parse(String(j.calls.find((c) => c.url.pathname.endsWith("/execute"))!.init?.body)).requestId).toBe("req-1");
  });

  it("rejects a transaction where the taker is only a non-signing account", async () => {
    const j = jupiterWithExecute({ body: { status: "Success", signature: "5sig" } });
    const h = harness({ jupiter: j.fetchFn });
    const requestId = await orderFor(h);
    // MAKER is the only signer; TAKER sits among the read-only, unsigned keys.
    const pk = [...decodeBase58(TAKER)!];
    const maker = [...decodeBase58(MINTS.jup)!];
    const bytes = [1, ...new Array<number>(64).fill(7), 0x80, 1, 0, 1, 2, ...maker, ...pk, ...new Array<number>(32).fill(1), 0, 0];
    const r = await h.post("/v1/swap/execute", { requestId, signedTransaction: btoa(String.fromCharCode(...bytes)) });
    expect(r.status).toBe(400);
    expect(j.calls.filter((c) => c.url.pathname.endsWith("/execute"))).toEqual([]);
  });

  it("validates the body", async () => {
    const h = harness({ jupiter: jupiter(() => ({ body: {} })).fetchFn });
    expect((await h.post("/v1/swap/execute", { requestId: "", signedTransaction: "AQ==" })).status).toBe(400);
    expect((await h.post("/v1/swap/execute", { requestId: "r", signedTransaction: "not base64!" })).status).toBe(400);
    expect((await h.post("/v1/swap/execute", { requestId: "r", signedTransaction: "AQAAAA==" })).status).toBe(400);
  });
});

describe("swap limits and decimals", () => {
  it("caps a buy at 100 SOL", async () => {
    const j = jupiter(() => ({ body: ORDER_OK }));
    const h = harness({ jupiter: j.fetchFn });
    expect((await h.get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=100000000000&taker=${TAKER}`)).status).toBe(200);
    const r = await h.get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=100000000001&taker=${TAKER}`);
    expect(r.status).toBe(400);
    expect(((await r.json()) as any).error.code).toBe("BAD_REQUEST");
  });

  it("takes decimals from a cached verdict instead of calling CoinGecko", async () => {
    const h = harness({ jupiter: jupiter(() => ({ body: ORDER_OK })).fetchFn });
    expect((await h.get(`/v1/token/${MINTS.bonk}/verdict`)).status).toBe(200);
    const n = h.cg.calls.length;
    const body = (await (await h.get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=10000000&taker=${TAKER}`)).json()) as any;
    expect(body.outAmountUi).toBe("987654.321");
    expect(h.cg.calls.length).toBe(n);
  });

  it("unknown decimals: outAmountUi and minOutAmountUi are null, never the raw amount", async () => {
    const h = harness({ jupiter: jupiter(() => ({ body: ORDER_OK })).fetchFn });
    h.cg.fail.token = 503;
    const body = (await (await h.get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=10000000&taker=${TAKER}`)).json()) as any;
    expect(body.outAmount).toBe("98765432100");
    expect(body.outAmountUi).toBeNull();
    expect(body.minOutAmount).toBe("98271604939");
    expect(body.minOutAmountUi).toBeNull();
  });

  it("persists decimals fetched for a swap to KV once", async () => {
    const h = harness({ jupiter: jupiter(() => ({ body: ORDER_OK })).fetchFn });
    await h.get(`/v1/swap/order?mint=${MINTS.bonk}&lamports=10000000&taker=${TAKER}`);
    expect(h.kv.store.has(`dec:${MINTS.bonk}`)).toBe(true);
    expect(h.kv.puts).toBe(1);
  });
});

describe("toUi", () => {
  it.each([
    ["98765432100", 5, "987654.321"],
    ["1", 9, "0.000000001"],
    ["1000000", 6, "1"],
    ["0", 6, "0"],
    ["123", 0, "123"],
  ])("%s / 10^%s = %s", (raw, d, want) => expect(toUi(raw, d)).toBe(want));
});
