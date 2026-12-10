import { Hono } from "hono";
import type { AppVars } from "../app";
import type { Env } from "../env";
import { JupiterClient, orderError, WSOL_MINT, type JupOrder } from "../jupiter/client";
import { isAddress } from "../lib/base58";
import { TTL } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { fixed, toUi } from "../lib/num";
import type { Services } from "../services";

export const swapRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

function jupiter(s: Services): JupiterClient {
  return new JupiterClient({ apiKey: s.env.JUPITER_API_KEY || undefined, fetch: s.fetch });
}

export { toUi };

async function decimalsOf(s: Services, mint: string): Promise<number | null> {
  const cached = await s.cache.get<number>(`dec:${mint}`);
  if (typeof cached === "number") return cached;
  const r = await s.cg.token(mint);
  const d = r.ok ? r.data.data.attributes.decimals : null;
  if (typeof d === "number") {
    await s.cache.put(`dec:${mint}`, d, TTL.decimals);
    return d;
  }
  return null;
}

const SOL_DECIMALS = 9;
const U64_MAX = 18446744073709551615n;

function priceImpactPct(order: JupOrder): string | null {
  const impact =
    typeof order.priceImpact === "number"
      ? Math.abs(order.priceImpact)
      : order.priceImpactPct !== undefined && Number.isFinite(Number(order.priceImpactPct))
        ? Math.abs(Number(order.priceImpactPct) * 100)
        : null;
  return fixed(impact, 4);
}

function rawOrNull(v: unknown): string | null {
  if (typeof v === "string" && /^\d+$/.test(v)) return v;
  if (typeof v === "number" && Number.isSafeInteger(v) && v >= 0) return String(v);
  return null;
}

/** Shared /order and /sell body (contract v1.1). `outDecimals`: decimals of the output mint, if known. */
function orderBody(order: JupOrder, o: { inputMint: string; outputMint: string; inAmount: string; inLamports: string; outDecimals: number | null }) {
  const outAmount = String(order.outAmount ?? "0");
  const minOut = rawOrNull(order.otherAmountThreshold);
  const ui = (raw: string) => (o.outDecimals !== null ? toUi(raw, o.outDecimals) : raw);
  return {
    requestId: order.requestId!,
    transaction: order.transaction!,
    lastValidBlockHeight: order.lastValidBlockHeight !== undefined ? String(order.lastValidBlockHeight) : "",
    inLamports: o.inLamports,
    outAmount,
    outAmountUi: ui(outAmount),
    priceImpactPct: priceImpactPct(order),
    feeBps: typeof order.feeBps === "number" ? order.feeBps : 0,
    router: order.router ?? order.swapType ?? "unknown",
    inputMint: order.inputMint ?? o.inputMint,
    outputMint: order.outputMint ?? o.outputMint,
    inAmount: rawOrNull(order.inAmount) ?? o.inAmount,
    minOutAmount: minOut,
    minOutAmountUi: minOut !== null && o.outDecimals !== null ? toUi(minOut, o.outDecimals) : null,
    slippageBps: typeof order.slippageBps === "number" ? order.slippageBps : null,
  };
}

function checkOrder(order: JupOrder, side: "buy" | "sell"): void {
  if (!order.transaction) throw orderError(order, side);
  if (!order.requestId) throw new ApiError("UPSTREAM", "Jupiter returned no requestId.");
}

swapRoutes.get("/order", async (c) => {
  const s = c.var.services;
  const mint = c.req.query("mint") ?? "";
  const lamports = c.req.query("lamports") ?? "";
  const taker = c.req.query("taker") ?? "";
  if (!isAddress(mint)) throw new ApiError("BAD_REQUEST", "mint must be a base58 Solana address.");
  if (!isAddress(taker)) throw new ApiError("BAD_REQUEST", "taker must be a base58 Solana address.");
  if (!/^[1-9]\d{0,15}$/.test(lamports)) throw new ApiError("BAD_REQUEST", "lamports must be a positive integer.");

  const [order, decimals] = await Promise.all([
    jupiter(s).order({ inputMint: WSOL_MINT, outputMint: mint, amount: lamports, taker }),
    decimalsOf(s, mint),
  ]);
  checkOrder(order, "buy");
  const inLamports = rawOrNull(order.inAmount) ?? lamports;
  return c.json(orderBody(order, { inputMint: WSOL_MINT, outputMint: mint, inAmount: inLamports, inLamports, outDecimals: decimals }));
});

swapRoutes.get("/sell", async (c) => {
  const s = c.var.services;
  const mint = c.req.query("mint") ?? "";
  const amount = c.req.query("amount") ?? "";
  const taker = c.req.query("taker") ?? "";
  if (!isAddress(mint)) throw new ApiError("BAD_REQUEST", "mint must be a base58 Solana address.");
  if (!isAddress(taker)) throw new ApiError("BAD_REQUEST", "taker must be a base58 Solana address.");
  if (mint === WSOL_MINT) throw new ApiError("BAD_REQUEST", "mint must not be wrapped SOL.");
  if (!/^[1-9]\d{0,19}$/.test(amount) || BigInt(amount) > U64_MAX) throw new ApiError("BAD_REQUEST", "amount must be a positive integer of raw token units.");

  const order = await jupiter(s).order({ inputMint: mint, outputMint: WSOL_MINT, amount, taker });
  checkOrder(order, "sell");
  return c.json(orderBody(order, { inputMint: mint, outputMint: WSOL_MINT, inAmount: amount, inLamports: "0", outDecimals: SOL_DECIMALS }));
});

swapRoutes.post("/execute", async (c) => {
  const s = c.var.services;
  let body: Record<string, unknown>;
  try {
    body = (await c.req.json()) as Record<string, unknown>;
  } catch {
    throw new ApiError("BAD_REQUEST", "Body must be a JSON object.");
  }
  const { requestId, signedTransaction } = body ?? {};
  if (typeof requestId !== "string" || !requestId) throw new ApiError("BAD_REQUEST", "requestId is required.");
  if (typeof signedTransaction !== "string" || !/^[A-Za-z0-9+/]+={0,2}$/.test(signedTransaction))
    throw new ApiError("BAD_REQUEST", "signedTransaction must be base64.");

  const r = await jupiter(s).execute({ requestId, signedTransaction });
  if (r.status !== "Success" || !r.signature) {
    const why = r.error ?? "Swap was not executed.";
    throw new ApiError("SWAP_FAILED", `${why}${r.code !== undefined ? ` (code ${r.code})` : ""}`);
  }
  return c.json({ status: "Success", signature: r.signature, outAmount: r.totalOutputAmount ?? r.outputAmountResult ?? null });
});
