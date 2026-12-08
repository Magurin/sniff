import { Hono } from "hono";
import type { AppVars } from "../app";
import type { Env } from "../env";
import { JupiterClient, orderError } from "../jupiter/client";
import { isAddress } from "../lib/base58";
import { TTL } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { fixed } from "../lib/num";
import type { Services } from "../services";

export const swapRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

function jupiter(s: Services): JupiterClient {
  return new JupiterClient({ apiKey: s.env.JUPITER_API_KEY || undefined, fetch: s.fetch });
}

/** raw integer string + decimals -> decimal string, exact (no float). */
export function toUi(raw: string, decimals: number): string {
  if (!/^\d+$/.test(raw)) return "0";
  if (decimals <= 0) return raw.replace(/^0+(?=\d)/, "");
  const padded = raw.padStart(decimals + 1, "0");
  const int = padded.slice(0, -decimals).replace(/^0+(?=\d)/, "");
  const frac = padded.slice(-decimals).replace(/0+$/, "");
  return frac ? `${int}.${frac}` : int;
}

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

swapRoutes.get("/order", async (c) => {
  const s = c.var.services;
  const mint = c.req.query("mint") ?? "";
  const lamports = c.req.query("lamports") ?? "";
  const taker = c.req.query("taker") ?? "";
  if (!isAddress(mint)) throw new ApiError("BAD_REQUEST", "mint must be a base58 Solana address.");
  if (!isAddress(taker)) throw new ApiError("BAD_REQUEST", "taker must be a base58 Solana address.");
  if (!/^[1-9]\d{0,15}$/.test(lamports)) throw new ApiError("BAD_REQUEST", "lamports must be a positive integer.");

  const [order, decimals] = await Promise.all([jupiter(s).order({ mint, lamports, taker }), decimalsOf(s, mint)]);
  if (!order.transaction) throw orderError(order);
  if (!order.requestId) throw new ApiError("UPSTREAM", "Jupiter returned no requestId.");

  const outAmount = String(order.outAmount ?? "0");
  const impact =
    typeof order.priceImpact === "number"
      ? Math.abs(order.priceImpact)
      : order.priceImpactPct !== undefined && Number.isFinite(Number(order.priceImpactPct))
        ? Math.abs(Number(order.priceImpactPct) * 100)
        : null;
  return c.json({
    requestId: order.requestId,
    transaction: order.transaction,
    lastValidBlockHeight: order.lastValidBlockHeight !== undefined ? String(order.lastValidBlockHeight) : "",
    inLamports: String(order.inAmount ?? lamports),
    outAmount,
    outAmountUi: decimals !== null ? toUi(outAmount, decimals) : outAmount,
    priceImpactPct: fixed(impact, 4),
    feeBps: typeof order.feeBps === "number" ? order.feeBps : 0,
    router: order.router ?? order.swapType ?? "unknown",
  });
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
