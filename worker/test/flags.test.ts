import { describe, expect, it } from "vitest";
import { parseVoteMessage, voteMessage } from "../src/flags/verify";
import { encodeBase58 } from "../src/lib/base58";
import { harness, MINTS } from "./helpers";

async function newWallet() {
  const kp = (await crypto.subtle.generateKey({ name: "Ed25519" }, true, ["sign", "verify"])) as CryptoKeyPair;
  const pub = new Uint8Array((await crypto.subtle.exportKey("raw", kp.publicKey)) as ArrayBuffer);
  return {
    address: encodeBase58(pub),
    sign: async (text: string) => encodeBase58(new Uint8Array(await crypto.subtle.sign({ name: "Ed25519" }, kp.privateKey, new TextEncoder().encode(text)))),
  };
}

type H = ReturnType<typeof harness>;

async function castVote(h: H, w: Awaited<ReturnType<typeof newWallet>>, mint: string, vote: "scam" | "legit", tamper?: (m: string) => string) {
  const n = (await (await h.post("/v1/auth/nonce", { wallet: w.address })).json()) as any;
  const message = voteMessage({ mint, vote, nonce: n.nonce, issued: n.issuedAt });
  const signed = tamper ? tamper(message) : message;
  const signature = await w.sign(signed);
  const body = { mint, vote, wallet: w.address, message, signature };
  const r = await h.post("/v1/flags", body);
  return { r, json: (await r.json()) as any, body, nonce: n };
}

describe("vote message", () => {
  it("round-trips the exact contract format", () => {
    const m = { mint: MINTS.bonk, vote: "scam" as const, nonce: "0123456789abcdef0123456789abcdef", issued: "2026-12-08T20:45:00Z" };
    const text = voteMessage(m);
    expect(text).toBe(`Sniff vote\nmint: ${MINTS.bonk}\nvote: scam\nnonce: 0123456789abcdef0123456789abcdef\nissued: 2026-12-08T20:45:00Z`);
    expect(parseVoteMessage(text)).toEqual(m);
    expect(parseVoteMessage(text + "\n")).toBeNull();
    expect(parseVoteMessage(text.replace(/\n/g, "\r\n"))).toBeNull();
  });
});

describe("POST /v1/auth/nonce", () => {
  it("returns a 32-hex nonce valid for 5 minutes", async () => {
    const h = harness();
    const w = await newWallet();
    const r = await h.post("/v1/auth/nonce", { wallet: w.address });
    expect(r.status).toBe(200);
    const j = (await r.json()) as any;
    expect(j.nonce).toMatch(/^[0-9a-f]{32}$/);
    expect(Date.parse(j.expiresAt) - Date.parse(j.issuedAt)).toBe(5 * 60 * 1000);
  });

  it("rejects a malformed wallet", async () => {
    const r = await harness().post("/v1/auth/nonce", { wallet: "nope" });
    expect(r.status).toBe(400);
  });
});

describe("POST /v1/flags", () => {
  it("accepts a valid signed vote and counts it", async () => {
    const h = harness();
    const w = await newWallet();
    const { r, json } = await castVote(h, w, MINTS.bonk, "scam");
    expect(r.status).toBe(200);
    expect(json).toEqual({ community: { scam: 1, legit: 0, verifiedScam: 0, verifiedLegit: 0 }, verified: false });
  });

  it("nonce is single use", async () => {
    const h = harness();
    const w = await newWallet();
    const { body } = await castVote(h, w, MINTS.bonk, "legit");
    const replay = await h.post("/v1/flags", body);
    expect(replay.status).toBe(401);
    expect(((await replay.json()) as any).error.code).toBe("INVALID_SIGNATURE");
  });

  it("expired nonce is rejected", async () => {
    const h = harness();
    const w = await newWallet();
    const n = (await (await h.post("/v1/auth/nonce", { wallet: w.address })).json()) as any;
    h.clock.now += 5 * 60 * 1000 + 1;
    const message = voteMessage({ mint: MINTS.bonk, vote: "scam", nonce: n.nonce, issued: n.issuedAt });
    const r = await h.post("/v1/flags", { mint: MINTS.bonk, vote: "scam", wallet: w.address, message, signature: await w.sign(message) });
    expect(r.status).toBe(401);
  });

  it("signature over different text is rejected", async () => {
    const h = harness();
    const { r } = await castVote(h, await newWallet(), MINTS.bonk, "scam", (m) => m.replace("scam", "legit"));
    expect(r.status).toBe(401);
  });

  it("signature by another wallet is rejected", async () => {
    const h = harness();
    const a = await newWallet();
    const b = await newWallet();
    const n = (await (await h.post("/v1/auth/nonce", { wallet: a.address })).json()) as any;
    const message = voteMessage({ mint: MINTS.bonk, vote: "scam", nonce: n.nonce, issued: n.issuedAt });
    const r = await h.post("/v1/flags", { mint: MINTS.bonk, vote: "scam", wallet: a.address, message, signature: await b.sign(message) });
    expect(r.status).toBe(401);
  });

  it("nonce issued to another wallet is rejected", async () => {
    const h = harness();
    const a = await newWallet();
    const b = await newWallet();
    const n = (await (await h.post("/v1/auth/nonce", { wallet: a.address })).json()) as any;
    const message = voteMessage({ mint: MINTS.bonk, vote: "scam", nonce: n.nonce, issued: n.issuedAt });
    const r = await h.post("/v1/flags", { mint: MINTS.bonk, vote: "scam", wallet: b.address, message, signature: await b.sign(message) });
    expect(r.status).toBe(401);
  });

  it("body fields must equal message fields", async () => {
    const h = harness();
    const w = await newWallet();
    const n = (await (await h.post("/v1/auth/nonce", { wallet: w.address })).json()) as any;
    const message = voteMessage({ mint: MINTS.bonk, vote: "scam", nonce: n.nonce, issued: n.issuedAt });
    const r = await h.post("/v1/flags", { mint: MINTS.bonk, vote: "legit", wallet: w.address, message, signature: await w.sign(message) });
    expect(r.status).toBe(401);
  });

  it("issued time must match the nonce", async () => {
    const h = harness();
    const w = await newWallet();
    const n = (await (await h.post("/v1/auth/nonce", { wallet: w.address })).json()) as any;
    const message = voteMessage({ mint: MINTS.bonk, vote: "scam", nonce: n.nonce, issued: "2020-01-01T00:00:00Z" });
    const r = await h.post("/v1/flags", { mint: MINTS.bonk, vote: "scam", wallet: w.address, message, signature: await w.sign(message) });
    expect(r.status).toBe(401);
  });

  it("malformed body -> 400", async () => {
    const h = harness();
    expect((await h.post("/v1/flags", { mint: "x" })).status).toBe(400);
    expect((await h.post("/v1/flags", { mint: MINTS.bonk, vote: "meh", wallet: MINTS.jup, message: "", signature: "" })).status).toBe(400);
  });

  it("one vote per wallet and token; a new vote replaces the old one", async () => {
    const h = harness();
    const w = await newWallet();
    await castVote(h, w, MINTS.bonk, "scam");
    const { json } = await castVote(h, w, MINTS.bonk, "legit");
    expect(json.community).toEqual({ scam: 0, legit: 1, verifiedScam: 0, verifiedLegit: 0 });
  });

  it("Genesis Token holders are verified and keyed by the SGT mint", async () => {
    const sgtOf = new Map<string, string>();
    const h = harness({ overrides: { sgt: async (wallet) => sgtOf.get(wallet) ?? null } });
    const a = await newWallet();
    const b = await newWallet();
    const c = await newWallet();
    sgtOf.set(a.address, "SGTmint111111111111111111111111111111111111");
    const r1 = await castVote(h, a, MINTS.bonk, "legit");
    expect(r1.json.verified).toBe(true);
    expect(r1.json.community).toEqual({ scam: 0, legit: 1, verifiedScam: 0, verifiedLegit: 1 });
    // The same SGT moved to wallet b: still one verified vote for this token.
    sgtOf.delete(a.address);
    sgtOf.set(b.address, "SGTmint111111111111111111111111111111111111");
    const r2 = await castVote(h, b, MINTS.bonk, "scam");
    expect(r2.json.community).toEqual({ scam: 1, legit: 0, verifiedScam: 1, verifiedLegit: 0 });
    const r3 = await castVote(h, c, MINTS.bonk, "scam");
    expect(r3.json).toEqual({ community: { scam: 2, legit: 0, verifiedScam: 1, verifiedLegit: 0 }, verified: false });
  });

  it("RPC failure during the SGT check stores the vote as unverified", async () => {
    const h = harness({ overrides: { sgt: async () => { throw new Error("rpc down"); } } });
    const { r, json } = await castVote(h, await newWallet(), MINTS.bonk, "scam");
    expect(r.status).toBe(200);
    expect(json.verified).toBe(false);
  });

  it("community counts show up in the verdict, fresh despite the verdict cache", async () => {
    const h = harness();
    expect(((await (await h.get(`/v1/token/${MINTS.bonk}/verdict`)).json()) as any).community.scam).toBe(0);
    await castVote(h, await newWallet(), MINTS.bonk, "scam");
    const v = (await (await h.get(`/v1/token/${MINTS.bonk}/verdict`)).json()) as any;
    expect(v.community).toEqual({ scam: 1, legit: 0, verifiedScam: 0, verifiedLegit: 0 });
  });

  it("nonces are stateless: D1 gets a row only for a vote with a valid signature", async () => {
    const h = harness();
    const used = async () => ((await h.env.DB!.prepare("SELECT COUNT(*) AS n FROM used_nonces").first<{ n: number }>())?.n ?? 0);
    const w = await newWallet();
    for (let i = 0; i < 3; i++) await h.post("/v1/auth/nonce", { wallet: w.address });
    expect(await used()).toBe(0);
    await castVote(h, w, MINTS.bonk, "scam", (m) => m.replace("scam", "legit"));
    expect(await used()).toBe(0);
    await castVote(h, w, MINTS.bonk, "scam");
    expect(await used()).toBe(1);
  });

  it("two nonces issued in the same second are distinct", async () => {
    const h = harness();
    const w = await newWallet();
    const a = (await (await h.post("/v1/auth/nonce", { wallet: w.address })).json()) as any;
    const b = (await (await h.post("/v1/auth/nonce", { wallet: w.address })).json()) as any;
    expect(a.issuedAt).toBe(b.issuedAt);
    expect(a.nonce).not.toBe(b.nonce);
  });

  it("a nonce minted with another secret is rejected", async () => {
    const h = harness({ env: { NONCE_SECRET: "one" } });
    const h2 = harness({ env: { NONCE_SECRET: "two" } });
    const w = await newWallet();
    const n = (await (await h2.post("/v1/auth/nonce", { wallet: w.address })).json()) as any;
    const message = voteMessage({ mint: MINTS.bonk, vote: "scam", nonce: n.nonce, issued: n.issuedAt });
    const r = await h.post("/v1/flags", { mint: MINTS.bonk, vote: "scam", wallet: w.address, message, signature: await w.sign(message) });
    expect(r.status).toBe(401);
  });

  it("expired used nonces are cleaned up after a later vote", async () => {
    const h = harness();
    const used = async () => ((await h.env.DB!.prepare("SELECT COUNT(*) AS n FROM used_nonces").first<{ n: number }>())?.n ?? 0);
    await castVote(h, await newWallet(), MINTS.bonk, "scam");
    h.clock.now += 10 * 60 * 1000;
    await castVote(h, await newWallet(), MINTS.bonk, "scam");
    expect(await used()).toBe(1);
  });

  it("without D1 the vote endpoints answer UPSTREAM", async () => {
    const h = harness({ env: { DB: undefined } });
    const r = await h.post("/v1/auth/nonce", { wallet: MINTS.jup });
    expect(r.status).toBe(502);
  });
});
