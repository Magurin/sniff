import { describe, expect, it } from "vitest";
import { toUi } from "../src/routes/swap";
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
      requestId: "req-1",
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
      requestId: "req-sell",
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

describe("POST /v1/swap/execute", () => {
  it("returns signature on Success", async () => {
    const j = jupiter(() => ({ body: { status: "Success", signature: "5sig", code: 0, totalOutputAmount: "98765432100" } }));
    const h = harness({ jupiter: j.fetchFn });
    const r = await h.post("/v1/swap/execute", { requestId: "req-1", signedTransaction: "AQAAAA==" });
    expect(r.status).toBe(200);
    expect(await r.json()).toEqual({ status: "Success", signature: "5sig", outAmount: "98765432100" });
    expect(j.calls[0]!.url.pathname).toBe("/swap/v2/execute");
    expect(JSON.parse(String(j.calls[0]!.init?.body))).toEqual({ signedTransaction: "AQAAAA==", requestId: "req-1" });
  });

  it("Failed -> 502 SWAP_FAILED with Jupiter's error", async () => {
    const j = jupiter(() => ({ body: { status: "Failed", signature: "5sig", error: "Transaction expired", code: -1005 } }));
    const r = await harness({ jupiter: j.fetchFn }).post("/v1/swap/execute", { requestId: "req-1", signedTransaction: "AQAAAA==" });
    expect(r.status).toBe(502);
    expect(((await r.json()) as any).error).toEqual({ code: "SWAP_FAILED", message: "Transaction expired (code -1005)" });
  });

  it("Jupiter 400 (invalid signed tx) -> SWAP_FAILED", async () => {
    const j = jupiter(() => ({ status: 400, body: { error: "Invalid signed transaction", code: -2 } }));
    const r = await harness({ jupiter: j.fetchFn }).post("/v1/swap/execute", { requestId: "req-1", signedTransaction: "AQAAAA==" });
    expect(((await r.json()) as any).error.code).toBe("SWAP_FAILED");
  });

  it("validates the body", async () => {
    const h = harness({ jupiter: jupiter(() => ({ body: {} })).fetchFn });
    expect((await h.post("/v1/swap/execute", { requestId: "", signedTransaction: "AQ==" })).status).toBe(400);
    expect((await h.post("/v1/swap/execute", { requestId: "r", signedTransaction: "not base64!" })).status).toBe(400);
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
