import { Hono } from "hono";
import type { AppVars } from "../app";
import type { Env } from "../env";
import { JupiterClient, orderError, WSOL_MINT, type JupOrder } from "../jupiter/client";
import { isAddress } from "../lib/base58";
import { feePayerOf, unwrapRequestId, wrapRequestId } from "../jupiter/orders";
import { TTL } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { fixed, toUi } from "../lib/num";
import { serverSecret } from "../lib/secret";
import type { Services } from "../services";
import type { VerdictResponse } from "../verdict/types";

export const swapRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

function jupiter(s: Services): JupiterClient {
  return new JupiterClient({ apiKey: s.env.JUPITER_API_KEY || undefined, fetch: s.fetch });
}

export { toUi };

function validDecimals(d: unknown): d is number {
  return typeof d === "number" && Number.isInteger(d) && d >= 0 && d <= 30;
}

/**
 * Decimals of the bought token: memory/KV, then a cached verdict (the app has almost always just
 * shown one), and only then a CoinGecko call, whose answer is persisted to KV (written once per mint).
 */
async function decimalsOf(s: Services, mint: string): Promise<number | null> {
  const key = `dec:${mint}`;
  const cached = await s.cache.get<number>(key);
  if (validDecimals(cached)) return cached;
  for (const depth of ["fast", "full"] as const) {
    const v = await s.cache.get<VerdictResponse>(`verdict:${depth}:${mint}`);
    const d = v?.mint === mint ? v.token?.decimals : undefined;
    if (validDecimals(d)) return d;
  }
  try {
    const r = await s.cg.token(mint);
    const d = r.ok ? r.data?.data?.attributes?.decimals : null;
    if (validDecimals(d)) {
      await s.cache.put(key, d, TTL.decimals, { persist: true });
      return d;
    }
  } catch (e) {
    // CoinGecko budget breaker: the order still works, amounts stay raw.
    console.warn("decimals lookup failed", mint, (e as Error)?.message ?? String(e));
  }
  return null;
}

const SOL_DECIMALS = 9;
const U64_MAX = 18446744073709551615n;
/** Largest buy the proxy builds: 100 SOL. */
export const MAX_BUY_LAMPORTS = 100n * 1_000_000_000n;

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

/**
 * Shared /order and /sell body (contract v1.1). `outDecimals`: decimals of the output mint, if known.
 * `requestId` is Jupiter's id wrapped by `wrapRequestId` (opaque to clients).
 */
function orderBody(order: JupOrder, o: { requestId: string; inputMint: string; outputMint: string; inAmount: string; inLamports: string; outDecimals: number | null }) {
  const outAmount = String(order.outAmount ?? "0");
  const minOut = rawOrNull(order.otherAmountThreshold);
  const ui = (raw: string) => (o.outDecimals !== null ? toUi(raw, o.outDecimals) : raw);
  return {
    requestId: o.requestId,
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
  if (BigInt(lamports) > MAX_BUY_LAMPORTS) throw new ApiError("BAD_REQUEST", "lamports must be at most 100 SOL (100000000000).");
  if (mint === WSOL_MINT) throw new ApiError("BAD_REQUEST", "mint must not be wrapped SOL.");

  const [order, decimals] = await Promise.all([
    jupiter(s).order({ inputMint: WSOL_MINT, outputMint: mint, amount: lamports, taker }),
    decimalsOf(s, mint),
  ]);
  checkOrder(order, "buy");
  const inLamports = rawOrNull(order.inAmount) ?? lamports;
  const requestId = await wrapRequestId(serverSecret(s.env), order.requestId!, taker, s.now());
  return c.json(orderBody(order, { requestId, inputMint: WSOL_MINT, outputMint: mint, inAmount: inLamports, inLamports, outDecimals: decimals }));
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
  const requestId = await wrapRequestId(serverSecret(s.env), order.requestId!, taker, s.now());
  return c.json(orderBody(order, { requestId, inputMint: mint, outputMint: WSOL_MINT, inAmount: amount, inLamports: "0", outDecimals: SOL_DECIMALS }));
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
  if (typeof signedTransaction !== "string" || signedTransaction.length > 4096 || !/^[A-Za-z0-9+/]+={0,2}$/.test(signedTransaction))
    throw new ApiError("BAD_REQUEST", "signedTransaction must be base64.");
  if (requestId.length > 256) throw new ApiError("BAD_REQUEST", "Unknown or expired order.");

  // Only orders this Worker issued in the last few minutes, executed by the wallet they were built for:
  // the proxy is not a free relay for someone else's Jupiter traffic.
  const taker = feePayerOf(signedTransaction);
  if (!taker) throw new ApiError("BAD_REQUEST", "signedTransaction is not a Solana transaction.");
  const jupRequestId = await unwrapRequestId(serverSecret(s.env), requestId, taker, s.now());
  if (!jupRequestId) throw new ApiError("BAD_REQUEST", "Unknown or expired order.");

  const r = await jupiter(s).execute({ requestId: jupRequestId, signedTransaction });
  if (r.status !== "Success" || !r.signature) {
    const why = r.error ?? "Swap was not executed.";
    throw new ApiError("SWAP_FAILED", `${why}${r.code !== undefined ? ` (code ${r.code})` : ""}`);
  }
  return c.json({ status: "Success", signature: r.signature, outAmount: r.totalOutputAmount ?? r.outputAmountResult ?? null });
});
